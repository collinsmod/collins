//! Byte sources handed to libav through `cav_io` callbacks.
//!
//! The demuxer may open several streams (the main URL plus HLS playlists and segments); each becomes a boxed
//! [`Source`] whose pointer libav keeps until it calls `close`.

use std::ffi::{CStr, c_char, c_int, c_void};
use std::fs::File;
use std::io::{Cursor, Read, Seek, SeekFrom};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};

use super::ffi::{CAV_SEEK_SIZE, CavIo};
use super::twitch_ads;
use crate::net::{HttpClient, HttpStream, redact};

/// Shared state for every stream one input opens.
pub struct IoContext {
    pub client: Arc<HttpClient>,
    pub headers: Vec<(String, String)>,
    pub interrupted: Arc<AtomicBool>,
    /// Local files are only for tests and the benchmark tool, never for URLs that came from a server.
    pub allow_files: bool,
}

enum Source {
    Http(HttpStream),
    File { file: File, size: u64 },
    /// A playlist rewritten before the demuxer reads it.
    Memory(Cursor<Vec<u8>>),
}

/// Twitch media playlists are small and refetched every few seconds; read them whole so ads can be cut out.
const MAX_PLAYLIST_BYTES: u64 = 2 * 1024 * 1024;

impl IoContext {
    fn open_source(&self, url: &str) -> Option<Source> {
        if let Some(path) = url.strip_prefix("file:") {
            if !self.allow_files {
                log::warn!("Refusing local file access");
                return None;
            }
            let file = File::open(path.trim_start_matches("//")).ok()?;
            let size = file.metadata().ok()?.len();
            return Some(Source::File { file, size });
        }
        if url.starts_with("crypto+") {
            log::warn!("Encrypted HLS segments are not supported: {}", redact(url));
            return None;
        }
        if twitch_ads::is_twitch_playlist(url) {
            return match self.client.get_text(url, &self.headers, MAX_PLAYLIST_BYTES) {
                Ok(text) => Some(Source::Memory(Cursor::new(twitch_ads::strip_ads(&text).into_bytes()))),
                Err(e) => {
                    log::warn!("Could not load {}: {e}", redact(url));
                    None
                }
            };
        }
        match HttpStream::open(self.client.clone(), url, self.headers.clone(), self.interrupted.clone()) {
            Ok(stream) => Some(Source::Http(stream)),
            Err(e) => {
                log::warn!("Could not open {}: {e}", redact(url));
                None
            }
        }
    }

    /// Callback table pointing at this context. The context must outlive every stream opened through it.
    pub fn callbacks(self: &Box<Self>) -> CavIo {
        CavIo {
            opaque: (&**self as *const IoContext) as *mut c_void,
            open: io_open,
            read: io_read,
            seek: io_seek,
            close: io_close,
            interrupted: io_interrupted,
        }
    }
}

unsafe extern "C" fn io_open(opaque: *mut c_void, url: *const c_char) -> *mut c_void {
    let result = std::panic::catch_unwind(|| {
        // SAFETY: opaque is the IoContext registered in `callbacks`, alive for the input's lifetime.
        let context = unsafe { &*(opaque as *const IoContext) };
        // SAFETY: libav passes a NUL-terminated URL.
        let url = unsafe { CStr::from_ptr(url) }.to_string_lossy();
        context.open_source(&url).map(|s| Box::into_raw(Box::new(s)) as *mut c_void)
    });
    result.ok().flatten().unwrap_or(std::ptr::null_mut())
}

unsafe extern "C" fn io_read(stream: *mut c_void, buf: *mut u8, size: c_int) -> c_int {
    if size <= 0 {
        return 0;
    }
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        // SAFETY: stream came from io_open and is closed only through io_close.
        let source = unsafe { &mut *(stream as *mut Source) };
        // SAFETY: libav guarantees `size` writable bytes at `buf`.
        let out = unsafe { std::slice::from_raw_parts_mut(buf, size as usize) };
        let read = match source {
            Source::Http(http) => http.read(out),
            Source::File { file, .. } => file.read(out),
            Source::Memory(cursor) => cursor.read(out),
        };
        match read {
            Ok(n) => n as c_int,
            Err(_) => -1,
        }
    }));
    result.unwrap_or(-1)
}

unsafe extern "C" fn io_seek(stream: *mut c_void, offset: i64, whence: c_int) -> i64 {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        // SAFETY: as in io_read.
        let source = unsafe { &mut *(stream as *mut Source) };
        match source {
            Source::Http(http) => {
                let size = http.size();
                if whence == CAV_SEEK_SIZE {
                    return size.map_or(-1, |s| s as i64);
                }
                let target = match whence {
                    0 => Some(offset),
                    1 => Some(http.position() as i64 + offset),
                    2 => size.map(|s| s as i64 + offset),
                    _ => None,
                };
                match target {
                    Some(t) if t >= 0 => http.seek_to(t as u64).map_or(-1, |p| p as i64),
                    _ => -1,
                }
            }
            Source::File { file, size } => {
                if whence == CAV_SEEK_SIZE {
                    return *size as i64;
                }
                let from = match whence {
                    0 => SeekFrom::Start(offset.max(0) as u64),
                    1 => SeekFrom::Current(offset),
                    2 => SeekFrom::End(offset),
                    _ => return -1,
                };
                file.seek(from).map_or(-1, |p| p as i64)
            }
            Source::Memory(cursor) => {
                let size = cursor.get_ref().len() as i64;
                if whence == CAV_SEEK_SIZE {
                    return size;
                }
                let target = match whence {
                    0 => offset,
                    1 => cursor.position() as i64 + offset,
                    2 => size + offset,
                    _ => return -1,
                };
                if target < 0 {
                    return -1;
                }
                cursor.set_position(target as u64);
                target
            }
        }
    }));
    result.unwrap_or(-1)
}

unsafe extern "C" fn io_close(stream: *mut c_void) {
    if !stream.is_null() {
        // SAFETY: stream was created by Box::into_raw in io_open and libav closes it exactly once.
        drop(unsafe { Box::from_raw(stream as *mut Source) });
    }
}

unsafe extern "C" fn io_interrupted(opaque: *mut c_void) -> c_int {
    // SAFETY: as in io_open.
    let context = unsafe { &*(opaque as *const IoContext) };
    context.interrupted.load(Ordering::Relaxed) as c_int
}
