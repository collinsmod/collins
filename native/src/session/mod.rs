//! One playback session: inputs, decoders, bounded queues and the API the JVM polls.
//!
//! Threads: one reader per input (it also decodes audio, which is cheap) and one video decoder. Every queue
//! is bounded, so the network only runs ahead of playback by a few seconds.
//!
//! Seeking bumps a generation counter. Packets, frames and samples carry the generation they were produced
//! in, and anything from an older generation is dropped wherever it is found. That makes a seek take effect
//! immediately without stopping threads.
//!
//! A seek to a point already downloaded skips the network: the queued packets from the last keyframe before
//! the target on are kept, and their generation becomes an alias that still counts as current, so the
//! readers simply carry on where they were.

mod descriptor;
mod pcm;
mod queue;
mod worker;

use std::sync::atomic::{AtomicBool, AtomicI64, AtomicU8, AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;
use std::time::Duration;

pub use descriptor::Descriptor;

use crate::media::av::{Frame, Packet};
use crate::media::ffi::CavFrameInfo;
use crate::net::HttpClient;
use pcm::PcmBuffer;
use queue::BoundedQueue;

pub const STATE_OPENING: u8 = 0;
pub const STATE_READY: u8 = 1;
pub const STATE_ENDED: u8 = 2;
pub const STATE_FAILED: u8 = 3;

/// About 8 s at 60 fps; together with the audio buffer this is how far ahead a seek can land without the network.
const VIDEO_PACKET_CAPACITY: usize = 480;
const FRAME_CAPACITY: usize = 4;
const PCM_CAPACITY: Duration = Duration::from_secs(10);
const NOT_ENDED: u64 = u64::MAX;
/// No generation is aliased.
const NO_ALIAS: u64 = u64::MAX;

#[derive(Clone, Copy, Debug, Default)]
pub struct SessionInfo {
    pub duration_us: i64,
    pub width: i32,
    pub height: i32,
    pub frame_rate: f64,
    pub has_video: bool,
    pub has_audio: bool,
    pub seekable: bool,
    pub hardware: bool,
}

#[derive(Clone, Copy, Debug, Default)]
pub struct SessionStats {
    pub frames_decoded: u64,
    pub frames_dropped: u64,
    pub queued_frames: usize,
    pub queued_packets: usize,
    pub buffered_audio_ms: u64,
}

enum VideoItem {
    Packet(Packet, u64),
    End(u64),
}

struct TaggedFrame {
    frame: Frame,
    generation: u64,
    pts_us: Option<i64>,
}

struct Shared {
    stop: Arc<AtomicBool>,
    state: AtomicU8,
    error: Mutex<String>,
    info: Mutex<SessionInfo>,
    generation: AtomicU64,
    /// An older generation whose queued items count as current after a seek inside the buffer.
    alias: AtomicU64,
    seek_target_us: AtomicI64,
    video_packets: BoundedQueue<VideoItem>,
    frames: BoundedQueue<TaggedFrame>,
    pcm: PcmBuffer,
    readers: AtomicUsize,
    readers_at_end: AtomicUsize,
    video_ended_generation: AtomicU64,
    frames_decoded: AtomicU64,
    frames_dropped: AtomicU64,
}

impl Shared {
    fn fail(&self, message: String) {
        if self.stop.load(Ordering::Relaxed) {
            return;
        }
        log::warn!("Playback failed: {message}");
        *self.error.lock().unwrap_or_else(|p| p.into_inner()) = message;
        self.state.store(STATE_FAILED, Ordering::SeqCst);
    }

    fn mark_ready(&self) {
        let _ = self.state.compare_exchange(STATE_OPENING, STATE_READY, Ordering::SeqCst, Ordering::SeqCst);
    }

    fn is_stopped(&self) -> bool {
        self.stop.load(Ordering::Relaxed)
    }

    fn info(&self) -> SessionInfo {
        *self.info.lock().unwrap_or_else(|p| p.into_inner())
    }

    /// The generation an item tagged `generation` belongs to now: the current one for the alias.
    fn effective(&self, generation: u64) -> u64 {
        if generation == self.alias.load(Ordering::SeqCst) {
            self.generation.load(Ordering::SeqCst)
        } else {
            generation
        }
    }
}

/// How far before the end the input lands when asked to seek past it.
const END_MARGIN_US: i64 = 1_000_000;

/// Where the input seeks for a target. Some demuxers (HLS) fail to seek past the end and stay where they were,
/// and since everything before the target is dropped, the session would then download and decode the whole rest
/// of the media before showing its final picture. Seeking just before the end decodes only the last moments; the
/// target itself is unchanged, so they are still dropped and nothing plays. An unknown duration (0) changes nothing.
fn input_position(target_us: i64, duration_us: i64) -> i64 {
    if duration_us > END_MARGIN_US {
        target_us.min(duration_us - END_MARGIN_US)
    } else {
        target_us
    }
}

pub struct Session {
    shared: Arc<Shared>,
    threads: Arc<Mutex<Vec<JoinHandle<()>>>>,
    presented: Mutex<Option<TaggedFrame>>,
}

impl Session {
    /// Starts opening in the background and returns at once; poll [`Session::state`].
    pub fn start(descriptor: Descriptor, client: Arc<HttpClient>) -> Session {
        let channels = descriptor.audio_channels as usize;
        let shared = Arc::new(Shared {
            stop: Arc::new(AtomicBool::new(false)),
            state: AtomicU8::new(STATE_OPENING),
            error: Mutex::new(String::new()),
            info: Mutex::new(SessionInfo::default()),
            generation: AtomicU64::new(0),
            alias: AtomicU64::new(NO_ALIAS),
            seek_target_us: AtomicI64::new(descriptor.start_us.max(0)),
            video_packets: BoundedQueue::new(VIDEO_PACKET_CAPACITY),
            frames: BoundedQueue::new(FRAME_CAPACITY),
            pcm: PcmBuffer::new(channels, descriptor.audio_rate, PCM_CAPACITY),
            readers: AtomicUsize::new(0),
            readers_at_end: AtomicUsize::new(0),
            video_ended_generation: AtomicU64::new(NOT_ENDED),
            frames_decoded: AtomicU64::new(0),
            frames_dropped: AtomicU64::new(0),
        });
        let threads = Arc::new(Mutex::new(Vec::new()));
        let handle = {
            let (shared, threads) = (shared.clone(), threads.clone());
            std::thread::Builder::new()
                .name("Collins-Media-Open".into())
                .spawn(move || worker::run_main(shared, threads, descriptor, client))
        };
        match handle {
            Ok(handle) => threads.lock().unwrap_or_else(|p| p.into_inner()).push(handle),
            Err(e) => shared.fail(format!("could not start a thread: {e}")),
        }
        Session { shared, threads, presented: Mutex::new(None) }
    }

    pub fn state(&self) -> u8 {
        let state = self.shared.state.load(Ordering::SeqCst);
        if state != STATE_READY {
            return state;
        }
        let shared = &self.shared;
        let generation = shared.generation.load(Ordering::SeqCst);
        let info = shared.info();
        let readers = shared.readers.load(Ordering::SeqCst);
        let readers_done = readers > 0 && shared.readers_at_end.load(Ordering::SeqCst) >= readers;
        let video_done = !info.has_video || shared.video_ended_generation.load(Ordering::SeqCst) == generation;
        if readers_done && video_done && shared.frames.is_empty() && shared.pcm.buffered_frames() == 0 {
            STATE_ENDED
        } else {
            STATE_READY
        }
    }

    pub fn error(&self) -> String {
        self.shared.error.lock().unwrap_or_else(|p| p.into_inner()).clone()
    }

    pub fn info(&self) -> SessionInfo {
        self.shared.info()
    }

    pub fn stats(&self) -> SessionStats {
        let shared = &self.shared;
        SessionStats {
            frames_decoded: shared.frames_decoded.load(Ordering::Relaxed),
            frames_dropped: shared.frames_dropped.load(Ordering::Relaxed),
            queued_frames: shared.frames.len(),
            queued_packets: shared.video_packets.len(),
            buffered_audio_ms: shared.pcm.buffered_frames() as u64 * 1000 / shared.pcm.rate() as u64,
        }
    }

    /// Picks the newest frame due at `target_us` and keeps it alive until the next call.
    ///
    /// Returns its description when a different frame than last time should be shown, None when the current
    /// picture stays. The first frame after opening or seeking is shown even if it is not due yet, so a
    /// paused or buffering screen still has a picture. Only the render thread may call this.
    pub fn acquire_frame(&self, target_us: i64) -> Option<CavFrameInfo> {
        let shared = &self.shared;
        let generation = shared.generation.load(Ordering::SeqCst);
        let mut presented = self.presented.lock().unwrap_or_else(|p| p.into_inner());
        while shared.frames.pop_if(|f| f.generation != generation).is_some() {}
        let needs_first = presented.as_ref().is_none_or(|p| p.generation != generation);
        let mut chosen = None;
        if needs_first {
            chosen = shared.frames.pop_if(|_| true);
        }
        while let Some(next) = shared.frames.pop_if(|f| f.generation == generation && f.pts_us.is_none_or(|pts| pts <= target_us)) {
            if chosen.is_some() {
                shared.frames_dropped.fetch_add(1, Ordering::Relaxed);
            }
            chosen = Some(next);
        }
        let frame = chosen?;
        let info = frame.frame.info();
        *presented = Some(frame);
        Some(info)
    }

    /// Copies decoded audio into `out` (interleaved). Returns frames copied and the first frame's timestamp.
    pub fn read_audio(&self, out: &mut [i16]) -> (usize, Option<i64>) {
        let generation = self.shared.generation.load(Ordering::SeqCst);
        self.shared.pcm.read(generation, self.shared.alias.load(Ordering::SeqCst), out)
    }

    pub fn audio_channels(&self) -> usize {
        self.shared.pcm.channels()
    }

    pub fn seek(&self, target_us: i64) {
        let target_us = target_us.max(0);
        if self.seek_in_buffer(target_us) {
            return;
        }
        let shared = &self.shared;
        shared.alias.store(NO_ALIAS, Ordering::SeqCst);
        shared.seek_target_us.store(target_us, Ordering::SeqCst);
        shared.generation.fetch_add(1, Ordering::SeqCst);
        shared.video_packets.clear();
        shared.frames.clear();
        shared.pcm.clear();
        shared.video_ended_generation.store(NOT_ENDED, Ordering::SeqCst);
    }

    /// Seeks without the network when `target_us` lies ahead inside what is queued: video reaching past it and,
    /// when there is sound, samples covering it. Packets before the last keyframe at or before the target go.
    fn seek_in_buffer(&self, target_us: i64) -> bool {
        let shared = &self.shared;
        let info = shared.info();
        let current = shared.generation.load(Ordering::SeqCst);
        if target_us <= shared.seek_target_us.load(Ordering::SeqCst) || !info.has_video
            || shared.video_ended_generation.load(Ordering::SeqCst) == current
            || (info.has_audio && !shared.pcm.covers(current, target_us)) {
            return false;
        }
        let kept = shared.video_packets.with_items(|items| {
            let mut keyframe = None;
            let mut reaches_past = false;
            for (index, item) in items.iter().enumerate() {
                if let VideoItem::Packet(packet, generation) = item {
                    if shared.effective(*generation) != current {
                        continue;
                    }
                    let pts = packet.pts_us().unwrap_or(i64::MIN);
                    if packet.is_key() && pts <= target_us {
                        keyframe = Some(index);
                    }
                    reaches_past |= pts > target_us;
                }
            }
            if !reaches_past {
                return false;
            }
            // Without a keyframe before the target the decoder just reads on from where it is; it decodes many
            // times faster than real time, so skipping a few seconds of frames is still quicker than the network.
            if let Some(index) = keyframe {
                items.drain(..index);
            }
            true
        });
        if !kept {
            return false;
        }
        shared.seek_target_us.store(target_us, Ordering::SeqCst);
        shared.alias.store(current, Ordering::SeqCst);
        shared.generation.store(current + 1, Ordering::SeqCst);
        shared.frames.clear();
        shared.pcm.skip_to(current, current + 1, target_us);
        log::debug!("Seek to {} ms served from the buffer", target_us / 1000);
        true
    }

    /// Asks every thread to stop; blocked network reads end at their next timeout at the latest.
    pub fn kill(&self) {
        self.shared.stop.store(true, Ordering::SeqCst);
        self.shared.video_packets.wake();
        self.shared.frames.wake();
        self.shared.pcm.wake();
    }

    /// Stops and releases everything. Threads are joined in the background so the caller never waits for
    /// a slow server.
    pub fn close(self) {
        self.kill();
        let threads = std::mem::take(&mut *self.threads.lock().unwrap_or_else(|p| p.into_inner()));
        let late_threads = self.threads.clone();
        let _ = std::thread::Builder::new().name("Collins-Media-Reaper".into()).spawn(move || {
            for handle in threads {
                let _ = handle.join();
            }
            // Threads spawned while we were collecting the first batch.
            let rest = std::mem::take(&mut *late_threads.lock().unwrap_or_else(|p| p.into_inner()));
            for handle in rest {
                let _ = handle.join();
            }
            drop(self);
        });
    }
}

#[cfg(test)]
mod tests {
    use super::input_position;

    #[test]
    fn seek_past_the_end_lands_just_before_it() {
        assert_eq!(input_position(9_000_000_000, 634_600_000), 633_600_000);
    }

    #[test]
    fn seek_inside_the_media_is_unchanged() {
        assert_eq!(input_position(60_000_000, 634_600_000), 60_000_000);
    }

    #[test]
    fn unknown_duration_keeps_the_target() {
        assert_eq!(input_position(9_000_000_000, 0), 9_000_000_000);
    }
}
