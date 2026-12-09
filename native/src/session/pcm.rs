//! Decoded audio waiting for OpenAL, bounded by duration.

use std::collections::VecDeque;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Condvar, Mutex};
use std::time::Duration;

struct Chunk {
    generation: u64,
    pts_us: Option<i64>,
    samples: Vec<i16>,
    /// Samples of `samples` already handed out.
    offset: usize,
}

struct State {
    chunks: VecDeque<Chunk>,
    buffered_frames: usize,
}

pub struct PcmBuffer {
    state: Mutex<State>,
    changed: Condvar,
    channels: usize,
    rate: u32,
    capacity_frames: usize,
}

impl PcmBuffer {
    pub fn new(channels: usize, rate: u32, capacity: Duration) -> Self {
        PcmBuffer {
            state: Mutex::new(State { chunks: VecDeque::new(), buffered_frames: 0 }),
            changed: Condvar::new(),
            channels,
            rate,
            capacity_frames: (capacity.as_secs_f64() * rate as f64) as usize,
        }
    }

    pub fn channels(&self) -> usize {
        self.channels
    }

    pub fn rate(&self) -> u32 {
        self.rate
    }

    /// Appends samples, blocking while the buffer holds more than its capacity.
    pub fn push(&self, generation: u64, pts_us: Option<i64>, samples: &[i16], stop: &AtomicBool) -> bool {
        let mut state = self.state.lock().unwrap_or_else(|p| p.into_inner());
        while state.buffered_frames >= self.capacity_frames {
            if stop.load(Ordering::Relaxed) {
                return false;
            }
            state = self.changed.wait_timeout(state, Duration::from_millis(50)).unwrap_or_else(|p| p.into_inner()).0;
        }
        state.buffered_frames += samples.len() / self.channels;
        state.chunks.push_back(Chunk { generation, pts_us, samples: samples.to_vec(), offset: 0 });
        true
    }

    /// Copies up to `out.len() / channels` frames of `generation` (or of `alias`, an older generation that
    /// still counts as current) into `out`. Returns frames copied and the timestamp of the first one when known.
    pub fn read(&self, generation: u64, alias: u64, out: &mut [i16]) -> (usize, Option<i64>) {
        let mut state = self.state.lock().unwrap_or_else(|p| p.into_inner());
        let mut written = 0;
        let mut first_pts = None;
        while written < out.len() {
            let Some(chunk) = state.chunks.front_mut() else { break };
            if chunk.generation != generation && chunk.generation != alias {
                let frames = (chunk.samples.len() - chunk.offset) / self.channels;
                state.buffered_frames -= frames;
                state.chunks.pop_front();
                continue;
            }
            if written == 0 {
                first_pts = chunk.pts_us.map(|pts| pts + (chunk.offset / self.channels) as i64 * 1_000_000 / self.rate as i64);
            }
            let available = chunk.samples.len() - chunk.offset;
            let take = available.min(out.len() - written);
            out[written..written + take].copy_from_slice(&chunk.samples[chunk.offset..chunk.offset + take]);
            chunk.offset += take;
            written += take;
            let done = chunk.offset >= chunk.samples.len();
            state.buffered_frames -= take / self.channels;
            if done {
                state.chunks.pop_front();
            }
        }
        self.changed.notify_all();
        (written / self.channels, first_pts)
    }

    /// Whether samples of `generation` reach from at or before `target_us` to past it.
    pub fn covers(&self, generation: u64, target_us: i64) -> bool {
        let state = self.state.lock().unwrap_or_else(|p| p.into_inner());
        let mut starts_before = false;
        for chunk in state.chunks.iter().filter(|c| c.generation == generation) {
            let Some(pts) = chunk.pts_us else { return false };
            let start = pts + (chunk.offset / self.channels) as i64 * 1_000_000 / self.rate as i64;
            let end = pts + (chunk.samples.len() / self.channels) as i64 * 1_000_000 / self.rate as i64;
            starts_before |= start <= target_us;
            if starts_before && end > target_us {
                return true;
            }
        }
        false
    }

    /// Drops everything before `target_us` and hands the rest over to `to`, for a seek inside the buffer.
    pub fn skip_to(&self, from: u64, to: u64, target_us: i64) {
        let mut state = self.state.lock().unwrap_or_else(|p| p.into_inner());
        let (channels, rate) = (self.channels, self.rate as i64);
        let mut dropped = 0;
        state.chunks.retain_mut(|chunk| {
            if chunk.generation != from {
                dropped += (chunk.samples.len() - chunk.offset) / channels;
                return false;
            }
            chunk.generation = to;
            let Some(pts) = chunk.pts_us else { return true };
            let end = pts + (chunk.samples.len() / channels) as i64 * 1_000_000 / rate;
            if end <= target_us {
                dropped += (chunk.samples.len() - chunk.offset) / channels;
                return false;
            }
            let skip_to = (((target_us - pts).max(0) * rate / 1_000_000) as usize * channels).max(chunk.offset);
            dropped += (skip_to - chunk.offset) / channels;
            chunk.offset = skip_to;
            true
        });
        state.buffered_frames -= dropped;
        self.changed.notify_all();
    }

    pub fn buffered_frames(&self) -> usize {
        self.state.lock().unwrap_or_else(|p| p.into_inner()).buffered_frames
    }

    pub fn clear(&self) {
        let mut state = self.state.lock().unwrap_or_else(|p| p.into_inner());
        state.chunks.clear();
        state.buffered_frames = 0;
        self.changed.notify_all();
    }

    pub fn wake(&self) {
        self.changed.notify_all();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_span_chunks_and_keep_timestamps() {
        let pcm = PcmBuffer::new(1, 1000, Duration::from_secs(1));
        let stop = AtomicBool::new(false);
        pcm.push(0, Some(0), &[1, 2, 3], &stop);
        pcm.push(0, Some(3_000), &[4, 5], &stop);
        let mut out = [0; 2];
        assert_eq!(pcm.read(0, u64::MAX, &mut out), (2, Some(0)));
        let mut rest = [0; 4];
        let (frames, pts) = pcm.read(0, u64::MAX, &mut rest);
        assert_eq!(frames, 3);
        assert_eq!(pts, Some(2_000));
        assert_eq!(&rest[..3], &[3, 4, 5]);
    }

    #[test]
    fn stale_generations_are_dropped() {
        let pcm = PcmBuffer::new(2, 1000, Duration::from_secs(1));
        let stop = AtomicBool::new(false);
        pcm.push(1, Some(0), &[9, 9], &stop);
        pcm.push(2, Some(500), &[1, 2], &stop);
        let mut out = [0; 4];
        assert_eq!(pcm.read(2, u64::MAX, &mut out).0, 1);
        assert_eq!(&out[..2], &[1, 2]);
        assert_eq!(pcm.buffered_frames(), 0);
    }

    #[test]
    fn skipping_inside_the_buffer_keeps_what_follows() {
        let pcm = PcmBuffer::new(1, 1000, Duration::from_secs(10));
        let stop = AtomicBool::new(false);
        pcm.push(3, Some(0), &[1; 1000], &stop);
        pcm.push(3, Some(1_000_000), &[2; 1000], &stop);
        assert!(pcm.covers(3, 1_500_000));
        assert!(!pcm.covers(3, 2_500_000));

        pcm.skip_to(3, 4, 1_500_000);

        let mut out = [0; 600];
        let (frames, pts) = pcm.read(4, u64::MAX, &mut out);
        assert_eq!((frames, pts), (500, Some(1_500_000)));
        assert!(out[..500].iter().all(|&s| s == 2));
    }
}
