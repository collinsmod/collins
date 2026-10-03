//! A remote resource read like a file: sequential reads, cheap seeks, automatic reconnects.

use std::io::{self, Read};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use super::client::{HttpClient, NetError, RangeResponse, redact};

/// Sources that serve a single long request at playback speed. Bounded range requests keep seeking fast.
const PACED_CHUNK_BYTES: u64 = 8 * 1024 * 1024;
/// Forward seeks shorter than this are served by reading on instead of opening a new request.
const SKIP_FORWARD_BYTES: u64 = 256 * 1024;
const MAX_RECONNECTS: u32 = 4;
const RETRY_DELAYS: [Duration; 3] = [Duration::from_millis(300), Duration::from_millis(1000), Duration::from_millis(2500)];

pub struct HttpStream {
    client: Arc<HttpClient>,
    url: String,
    headers: Vec<(String, String)>,
    interrupted: Arc<AtomicBool>,
    position: u64,
    total: Option<u64>,
    body: Option<Box<dyn Read + Send>>,
    /// Exclusive end of the current request's range, when bounded.
    body_end: Option<u64>,
    chunk: Option<u64>,
    seekable: bool,
}

impl HttpStream {
    /// Opens the resource and reads its size from the first response.
    pub fn open(client: Arc<HttpClient>, url: &str, headers: Vec<(String, String)>, interrupted: Arc<AtomicBool>) -> Result<Self, NetError> {
        let chunk = is_paced(url).then_some(PACED_CHUNK_BYTES);
        let mut stream = HttpStream {
            client,
            url: url.to_string(),
            headers,
            interrupted,
            position: 0,
            total: None,
            body: None,
            body_end: None,
            chunk,
            seekable: true,
        };
        stream.open_at(0)?;
        Ok(stream)
    }

    pub fn size(&self) -> Option<u64> {
        self.total
    }

    fn open_at(&mut self, start: u64) -> Result<(), NetError> {
        let end = match (self.chunk, self.total) {
            (Some(chunk), Some(total)) => Some((start + chunk).min(total).saturating_sub(1)),
            (Some(chunk), None) => Some(start + chunk - 1),
            _ => None,
        };
        let RangeResponse { mut reader, start: actual_start, total, partial } = self.request_with_retries(start, end)?;
        log::trace!("Range {start}-{end:?} of {}: partial {partial}, total {total:?}", redact(&self.url));
        if total.is_some() {
            self.total = total;
        }
        if !partial {
            self.seekable = false;
            self.body_end = None;
            if actual_start < start {
                // The server ignored the range: skip ahead the slow way.
                io::copy(&mut (&mut reader).take(start - actual_start), &mut io::sink())
                    .map_err(|e| NetError::Io(e.to_string()))?;
            }
        } else {
            self.body_end = end.map(|e| e + 1);
        }
        self.position = start;
        self.body = Some(reader);
        Ok(())
    }

    /// Retries transient failures (rate limits, 5xx, dropped connections) with growing pauses, so one hiccup
    /// does not end playback. Client errors like 403/404 fail at once.
    fn request_with_retries(&self, start: u64, end: Option<u64>) -> Result<RangeResponse, NetError> {
        let mut attempt = 0;
        loop {
            match self.client.get_range(&self.url, &self.headers, start, end) {
                Ok(response) => return Ok(response),
                Err(e) => {
                    let transient = matches!(e, NetError::Io(_) | NetError::Status(429 | 500 | 502 | 503 | 504));
                    log::debug!("Range {start}-{end:?} of {} failed (attempt {}): {e}", redact(&self.url), attempt + 1);
                    if !transient || attempt >= RETRY_DELAYS.len() || self.interrupted.load(Ordering::Relaxed) {
                        return Err(e);
                    }
                    sleep_unless_interrupted(RETRY_DELAYS[attempt], &self.interrupted);
                    attempt += 1;
                }
            }
        }
    }

    pub fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let mut reconnects = 0;
        loop {
            if self.interrupted.load(Ordering::Relaxed) {
                return Err(io::Error::new(io::ErrorKind::Interrupted, "interrupted"));
            }
            if self.total.is_some_and(|total| self.position >= total) {
                return Ok(0);
            }
            if self.body.is_none() || self.body_end.is_some_and(|end| self.position >= end) {
                self.open_at(self.position).map_err(io::Error::other)?;
            }
            let body = self.body.as_mut().expect("body opened above");
            match body.read(buf) {
                Ok(0) => {
                    self.body = None;
                    let more_expected = self.total.is_some_and(|total| self.position < total);
                    if !more_expected {
                        return Ok(0);
                    }
                }
                Ok(n) => {
                    self.position += n as u64;
                    return Ok(n);
                }
                Err(e) if reconnects < MAX_RECONNECTS && self.seekable => {
                    log::debug!("Reconnecting to {} at {} after: {e}", redact(&self.url), self.position);
                    reconnects += 1;
                    self.body = None;
                }
                Err(e) => {
                    log::debug!("Read of {} at {} failed: {e}", redact(&self.url), self.position);
                    return Err(e);
                }
            }
        }
    }

    /// Moves the read position; the next read reopens the request lazily unless the skip is short.
    pub fn seek_to(&mut self, target: u64) -> io::Result<u64> {
        if target == self.position {
            return Ok(target);
        }
        let ahead = target.checked_sub(self.position);
        let within_body = self.body_end.is_none_or(|end| target < end);
        if let Some(distance) = ahead.filter(|d| *d <= SKIP_FORWARD_BYTES && within_body && self.body.is_some()) {
            let body = self.body.as_mut().expect("checked above");
            let skipped = io::copy(&mut body.take(distance), &mut io::sink())?;
            self.position += skipped;
            if skipped == distance {
                return Ok(target);
            }
        }
        if !self.seekable && target != 0 {
            return Err(io::Error::new(io::ErrorKind::Unsupported, "server does not support ranges"));
        }
        self.body = None;
        self.position = target;
        Ok(target)
    }

    pub fn position(&self) -> u64 {
        self.position
    }
}

fn sleep_unless_interrupted(total: Duration, interrupted: &AtomicBool) {
    let step = Duration::from_millis(50);
    let mut slept = Duration::ZERO;
    while slept < total && !interrupted.load(Ordering::Relaxed) {
        std::thread::sleep(step);
        slept += step;
    }
}

/// googlevideo serves `gir=yes` formats at roughly the video bitrate on one long request.
fn is_paced(url: &str) -> bool {
    url.contains(".googlevideo.com/")
}
