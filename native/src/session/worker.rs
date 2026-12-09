//! Background threads of a session.

use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;
use std::time::Duration;

use super::descriptor::{HwDecode, RgbaOutput, TrackSource};
use super::{Descriptor, SessionInfo, Shared, TaggedFrame, VideoItem, STATE_FAILED};
use crate::media::av::{AudioDecoder, Frame, Input, MediaError, Step, VideoDecoder};
use crate::media::hw;
use crate::media::io::IoContext;
use crate::net::{HttpClient, redact};

const IDLE: Duration = Duration::from_millis(20);

type Threads = Arc<Mutex<Vec<JoinHandle<()>>>>;

fn open_input(shared: &Shared, client: &Arc<HttpClient>, source: &TrackSource, allow_files: bool) -> Result<Input, MediaError> {
    let context = IoContext {
        client: client.clone(),
        headers: source.header_list(),
        interrupted: shared.stop.clone(),
        allow_files,
    };
    Input::open(&source.url, source.format.as_deref().filter(|f| !f.is_empty()), context)
}

fn spawn(threads: &Threads, name: &str, body: impl FnOnce() + Send + 'static) -> bool {
    match std::thread::Builder::new().name(name.into()).spawn(body) {
        Ok(handle) => {
            threads.lock().unwrap_or_else(|p| p.into_inner()).push(handle);
            true
        }
        Err(_) => false,
    }
}

/// Opens the main input and decoders, starts the other threads, then reads the main input until stopped.
pub(super) fn run_main(shared: Arc<Shared>, threads: Threads, descriptor: Descriptor, client: Arc<HttpClient>) {
    crate::media::init();
    let main = descriptor.main_source().clone();
    let mut input = match open_input(&shared, &client, &main, descriptor.allow_files) {
        Ok(input) => input,
        Err(MediaError::Interrupted) => return,
        Err(e) => return shared.fail(format!("{e} ({})", redact(&main.url))),
    };
    let stream_info = input.info();
    let wants_video = descriptor.video.is_some() && stream_info.video_index >= 0;
    let separate_audio = descriptor.separate_audio().cloned();
    let channels = descriptor.audio_channels as i32;
    let rate = descriptor.audio_rate as i32;

    let audio = if separate_audio.is_none() && stream_info.audio_index >= 0 {
        match AudioDecoder::open(&input, stream_info.audio_index, rate, channels) {
            Ok(decoder) => Some(decoder),
            Err(e) => {
                log::warn!("Audio disabled: {e}");
                None
            }
        }
    } else {
        None
    };
    let video = if wants_video {
        let use_hardware = match descriptor.hw_decode {
            HwDecode::Never => false,
            HwDecode::Always => true,
            HwDecode::Auto => hw::worth_using(&stream_info.codec_name(), stream_info.width, stream_info.height),
        };
        let device = if use_hardware { hw::shared_device() } else { None };
        match VideoDecoder::open(&input, stream_info.video_index, device) {
            Ok(decoder) => Some(decoder),
            Err(e) => return shared.fail(e.to_string()),
        }
    } else {
        None
    };
    if video.is_none() && audio.is_none() && separate_audio.is_none() {
        return shared.fail("no playable video or audio stream".into());
    }

    *shared.info.lock().unwrap_or_else(|p| p.into_inner()) = SessionInfo {
        duration_us: stream_info.duration_us,
        width: stream_info.width,
        height: stream_info.height,
        frame_rate: stream_info.frame_rate,
        has_video: video.is_some(),
        has_audio: audio.is_some() || separate_audio.is_some(),
        seekable: stream_info.seekable != 0,
        hardware: video.as_ref().is_some_and(VideoDecoder::is_hardware),
    };

    let start = shared.seek_target_us.load(Ordering::SeqCst);
    if start > 0 {
        if let Err(e) = input.seek(super::input_position(start, stream_info.duration_us)) {
            log::debug!("Initial seek failed, playing from the start: {e}");
        }
    }

    if let Some(decoder) = video {
        let worker_shared = shared.clone();
        let rgba = descriptor.rgba;
        if !spawn(&threads, "Collins-Media-Video", move || run_video(worker_shared, decoder, rgba)) {
            return shared_fail_thread(&shared);
        }
    }
    if let Some(source) = separate_audio {
        let (worker_shared, worker_client) = (shared.clone(), client.clone());
        let allow_files = descriptor.allow_files;
        shared.readers.fetch_add(1, Ordering::SeqCst);
        let body = move || run_audio_input(worker_shared, worker_client, source, allow_files, rate, channels);
        if !spawn(&threads, "Collins-Media-Audio", body) {
            return shared_fail_thread(&shared);
        }
    }
    shared.readers.fetch_add(1, Ordering::SeqCst);
    let video_stream = wants_video.then_some(stream_info.video_index);
    let audio_stream = audio.as_ref().map(|_| stream_info.audio_index);
    read_loop(&shared, &mut input, video_stream, audio_stream, audio);
}

fn shared_fail_thread(shared: &Shared) {
    shared.fail("could not start a decoder thread".into());
}

fn run_audio_input(shared: Arc<Shared>, client: Arc<HttpClient>, source: TrackSource, allow_files: bool, rate: i32, channels: i32) {
    let mut input = match open_input(&shared, &client, &source, allow_files) {
        Ok(input) => input,
        Err(MediaError::Interrupted) => return,
        Err(e) => return shared.fail(format!("audio: {e}")),
    };
    let index = input.info().audio_index;
    if index < 0 {
        return shared.fail("the audio source has no audio stream".into());
    }
    let decoder = match AudioDecoder::open(&input, index, rate, channels) {
        Ok(decoder) => decoder,
        Err(e) => return shared.fail(format!("audio: {e}")),
    };
    let start = shared.seek_target_us.load(Ordering::SeqCst);
    if start > 0 {
        let _ = input.seek(super::input_position(start, input.info().duration_us));
    }
    read_loop(&shared, &mut input, None, Some(index), Some(decoder));
}

/// Reads packets until stopped: video packets go to the video thread, audio is decoded right here.
/// After the end of the input it idles until a seek asks for more.
fn read_loop(shared: &Shared, input: &mut Input, video_stream: Option<i32>, audio_stream: Option<i32>, mut audio: Option<AudioDecoder>) {
    let mut generation = 0;
    let mut at_end = false;
    while !shared.is_stopped() && shared.state.load(Ordering::SeqCst) != STATE_FAILED {
        let current = shared.generation.load(Ordering::SeqCst);
        if current != generation && shared.alias.load(Ordering::SeqCst) == generation && current == generation + 1 {
            // The seek was served from what this reader already queued; carry on reading where it was.
            generation = current;
        } else if current != generation {
            generation = current;
            let target = shared.seek_target_us.load(Ordering::SeqCst);
            if let Err(e) = input.seek(super::input_position(target, shared.info().duration_us)) {
                log::debug!("Seek failed: {e}");
            }
            if let Some(decoder) = audio.as_mut() {
                decoder.flush();
            }
            if at_end {
                at_end = false;
                shared.readers_at_end.fetch_sub(1, Ordering::SeqCst);
            }
        }
        if at_end {
            std::thread::sleep(IDLE);
            continue;
        }
        match input.read() {
            Ok(Step::Item(packet)) => {
                let stream = packet.stream();
                if Some(stream) == video_stream {
                    if shared.video_packets.push(VideoItem::Packet(packet, generation), &shared.stop).is_err() {
                        return;
                    }
                } else if Some(stream) == audio_stream {
                    if let Some(decoder) = audio.as_mut() {
                        decode_audio(shared, decoder, Some(&packet), generation);
                    }
                }
            }
            Ok(Step::Again) => std::thread::sleep(Duration::from_millis(5)),
            Ok(Step::Eof) => {
                if video_stream.is_some() && shared.video_packets.push(VideoItem::End(generation), &shared.stop).is_err() {
                    return;
                }
                if let Some(decoder) = audio.as_mut() {
                    decode_audio(shared, decoder, None, generation);
                }
                at_end = true;
                shared.readers_at_end.fetch_add(1, Ordering::SeqCst);
                // Starting past the end yields no samples; without this an audio-only session never leaves OPENING.
                shared.mark_ready_if_audio_only();
            }
            Err(MediaError::Interrupted) => return,
            Err(e) => return shared.fail(e.to_string()),
        }
    }
}

fn decode_audio(shared: &Shared, decoder: &mut AudioDecoder, packet: Option<&crate::media::av::Packet>, generation: u64) {
    if let Err(e) = decoder.send(packet) {
        log::debug!("Audio packet skipped: {e}");
        return;
    }
    let target = shared.seek_target_us.load(Ordering::SeqCst);
    let channels = shared.pcm.channels();
    let rate = shared.pcm.rate() as i64;
    let result = decoder.drain_into(|samples, pts| {
        let (samples, pts) = trim_before(samples, pts, target, channels, rate);
        if !samples.is_empty() && shared.pcm.push(generation, pts, samples, &shared.stop) {
            shared.mark_ready_if_audio_only();
        }
    });
    if let Err(e) = result {
        log::debug!("Audio frame skipped: {e}");
    }
}

/// Drops the part of a chunk that lies before the seek target so playback starts exactly there.
fn trim_before(samples: &[i16], pts: Option<i64>, target_us: i64, channels: usize, rate: i64) -> (&[i16], Option<i64>) {
    let Some(pts) = pts else { return (samples, None) };
    if pts >= target_us {
        return (samples, Some(pts));
    }
    let skip_frames = ((target_us - pts) * rate / 1_000_000) as usize;
    let skip = (skip_frames * channels).min(samples.len());
    (&samples[skip..], Some(target_us))
}

/// What the video thread remembers about the current generation.
#[derive(Default)]
struct VideoProgress {
    /// Whether any frame of this generation reached the queue.
    shown: bool,
    /// The newest frame dropped for lying before the seek target; shown at the end when nothing else was.
    last_skipped: Option<Frame>,
}

fn run_video(shared: Arc<Shared>, mut decoder: VideoDecoder, rgba: Option<RgbaOutput>) {
    let mut decoder_generation = 0;
    let mut progress = VideoProgress::default();
    while let Some(item) = shared.video_packets.pop(&shared.stop) {
        let current = shared.generation.load(Ordering::SeqCst);
        let (packet, tagged) = match item {
            VideoItem::Packet(packet, generation) => (Some(packet), generation),
            VideoItem::End(generation) => (None, generation),
        };
        let generation = shared.effective(tagged);
        if generation != current {
            continue;
        }
        if tagged != generation && decoder_generation == tagged {
            // A seek inside the buffer: the stream goes on unbroken, so the decoder keeps its state.
            decoder_generation = generation;
            progress = VideoProgress::default();
        }
        if generation != decoder_generation {
            decoder.flush();
            decoder_generation = generation;
            progress = VideoProgress::default();
        }
        let result = match packet.as_ref() {
            Some(packet) => send_packet(&shared, &mut decoder, packet, generation, rgba, &mut progress),
            None => decoder.send(None).map(|_| ())
                .and_then(|_| receive_frames(&shared, &mut decoder, generation, rgba, &mut progress))
                .and_then(|_| show_last_skipped(&shared, &mut decoder, generation, rgba, &mut progress)),
        };
        match result {
            Ok(()) if packet.is_none() => {
                shared.video_ended_generation.store(generation, Ordering::SeqCst);
                // Starting past the end decodes nothing new; report the session as open so it can show as ended.
                shared.mark_ready();
                // A drained decoder must be flushed before it accepts packets again.
                decoder.flush();
                decoder_generation = u64::MAX;
            }
            Ok(()) => {}
            Err(e) => log::debug!("Video packet skipped: {e}"),
        }
        if shared.is_stopped() {
            return;
        }
    }
}

fn send_packet(shared: &Shared, decoder: &mut VideoDecoder, packet: &crate::media::av::Packet, generation: u64,
               rgba: Option<RgbaOutput>, progress: &mut VideoProgress) -> Result<(), MediaError> {
    loop {
        if decoder.send(Some(packet))? {
            return receive_frames(shared, decoder, generation, rgba, progress);
        }
        // The decoder is full: take frames out, then retry the same packet.
        receive_frames(shared, decoder, generation, rgba, progress)?;
        if shared.is_stopped() {
            return Ok(());
        }
    }
}

fn receive_frames(shared: &Shared, decoder: &mut VideoDecoder, generation: u64, rgba: Option<RgbaOutput>,
                  progress: &mut VideoProgress) -> Result<(), MediaError> {
    loop {
        match decoder.receive()? {
            Step::Item(frame) => {
                shared.frames_decoded.fetch_add(1, Ordering::Relaxed);
                if shared.generation.load(Ordering::SeqCst) != generation {
                    continue;
                }
                if frame.pts_us().is_some_and(|pts| pts < shared.seek_target_us.load(Ordering::SeqCst)) {
                    progress.last_skipped = Some(frame);
                    continue;
                }
                progress.last_skipped = None;
                if !push_frame(shared, decoder, frame, generation, rgba)? {
                    return Ok(());
                }
                progress.shown = true;
            }
            Step::Again | Step::Eof => return Ok(()),
        }
    }
}

/// A seek past the last frame would otherwise leave the screen empty; show the final picture instead.
fn show_last_skipped(shared: &Shared, decoder: &mut VideoDecoder, generation: u64, rgba: Option<RgbaOutput>,
                     progress: &mut VideoProgress) -> Result<(), MediaError> {
    if progress.shown {
        return Ok(());
    }
    if let Some(frame) = progress.last_skipped.take() {
        progress.shown = push_frame(shared, decoder, frame, generation, rgba)?;
    }
    Ok(())
}

/// Converts if needed and queues one frame; false when the session stopped while waiting for room.
fn push_frame(shared: &Shared, decoder: &mut VideoDecoder, frame: Frame, generation: u64, rgba: Option<RgbaOutput>)
              -> Result<bool, MediaError> {
    let pts_us = frame.pts_us();
    let frame = match rgba {
        Some(output) => {
            let info = frame.info();
            let (width, height) = output.fit(info.width, info.height);
            decoder.to_rgba(&frame, width, height)?
        }
        None => frame,
    };
    if shared.frames.push(TaggedFrame { frame, generation, pts_us }, &shared.stop).is_err() {
        return Ok(false);
    }
    shared.mark_ready();
    Ok(true)
}

impl Shared {
    fn mark_ready_if_audio_only(&self) {
        if !self.info().has_video {
            self.mark_ready();
        }
    }
}
