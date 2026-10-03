//! JNI entry points for `org.sawiq.collins.client.media.NativeMedia`.
//!
//! Every function takes primitives only. Output structs are written at Java-provided addresses with fixed
//! little-endian layouts documented on each function and mirrored in `NativeMedia.java`. Each entry point
//! catches panics so a bug here can never unwind into the JVM.
//!
//! Thread rules (enforced by the Java wrapper): `acquireFrame`, `seek` and `close` for one session run on the
//! render thread; `readAudio` may run on the audio thread; `kill` from anywhere.

#![allow(non_snake_case)]

use std::collections::HashMap;
use std::ffi::c_void;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard, OnceLock};

use crate::net::{FetchResponse, HttpClient, NetConfig};
use crate::session::{Descriptor, Session};

type Env = *mut c_void;
type Class = *mut c_void;

static SESSIONS: OnceLock<Mutex<HashMap<i64, Session>>> = OnceLock::new();
static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static CLIENT: Mutex<Option<(NetConfig, Arc<HttpClient>)>> = Mutex::new(None);
static RESPONSES: OnceLock<Mutex<HashMap<i64, FetchResponse>>> = OnceLock::new();

/// Largest API response the resolvers may read (a YouTube watch page is about 1–2 MiB).
const MAX_FETCH_BYTES: u64 = 8 * 1024 * 1024;

fn responses() -> MutexGuard<'static, HashMap<i64, FetchResponse>> {
    RESPONSES.get_or_init(|| Mutex::new(HashMap::new())).lock().unwrap_or_else(|p| p.into_inner())
}

#[derive(serde::Deserialize)]
struct FetchRequest {
    method: String,
    url: String,
    #[serde(default)]
    headers: std::collections::BTreeMap<String, String>,
    #[serde(default)]
    body: Option<String>,
    #[serde(default)]
    net: NetConfig,
}

fn sessions() -> MutexGuard<'static, HashMap<i64, Session>> {
    SESSIONS.get_or_init(|| Mutex::new(HashMap::new())).lock().unwrap_or_else(|p| p.into_inner())
}

fn guarded<T>(fallback: T, body: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(body)).unwrap_or_else(|_| {
        log::error!("Native media call panicked");
        fallback
    })
}

/// Shares one connection pool between sessions with the same network settings.
fn client_for(config: &NetConfig) -> Result<Arc<HttpClient>, String> {
    let mut cached = CLIENT.lock().unwrap_or_else(|p| p.into_inner());
    if let Some((cached_config, client)) = cached.as_ref() {
        if cached_config == config {
            return Ok(client.clone());
        }
    }
    let client = Arc::new(HttpClient::new(config.clone()).map_err(|e| e.to_string())?);
    *cached = Some((config.clone(), client.clone()));
    Ok(client)
}

/// Copies `text` as UTF-8 into `dst` (truncated to `capacity`) and returns the number of bytes written.
fn write_text(text: &str, dst: i64, capacity: i32) -> i32 {
    if dst == 0 || capacity <= 0 {
        return 0;
    }
    let bytes = text.as_bytes();
    let len = bytes.len().min(capacity as usize);
    // SAFETY: Java guarantees `capacity` writable bytes at `dst`.
    unsafe { std::ptr::copy_nonoverlapping(bytes.as_ptr(), dst as *mut u8, len) };
    len as i32
}

/// Writes `value` at `base + offset` without alignment requirements.
///
/// # Safety
/// `base + offset .. + size_of::<T>()` must be writable memory owned by the caller.
unsafe fn put<T: Copy>(base: i64, offset: usize, value: T) {
    // SAFETY: forwarded from the caller.
    unsafe { std::ptr::write_unaligned((base as usize + offset) as *mut T, value) };
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_abiVersion(_env: Env, _class: Class) -> i32 {
    crate::ABI_VERSION
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_setLogLevel(_env: Env, _class: Class, level: i32) {
    guarded((), || crate::logging::set_level(level));
}

/// Writes the libav version string; returns its length.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_libavVersion(_env: Env, _class: Class, dst: i64, capacity: i32) -> i32 {
    guarded(0, || write_text(&crate::media::libav_version(), dst, capacity))
}

/// Starts a session from a UTF-8 JSON descriptor. Returns a handle, or 0 with a message written to `err`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_open(
    _env: Env, _class: Class, json: i64, json_len: i32, err: i64, err_capacity: i32,
) -> i64 {
    guarded(0, || {
        if json == 0 || json_len <= 0 {
            write_text("empty descriptor", err, err_capacity);
            return 0;
        }
        // SAFETY: Java passes `json_len` readable bytes at `json`.
        let bytes = unsafe { std::slice::from_raw_parts(json as *const u8, json_len as usize) };
        let descriptor = match Descriptor::parse(bytes) {
            Ok(descriptor) => descriptor,
            Err(message) => {
                write_text(&message, err, err_capacity);
                return 0;
            }
        };
        let client = match client_for(&descriptor.net) {
            Ok(client) => client,
            Err(message) => {
                write_text(&message, err, err_capacity);
                return 0;
            }
        };
        let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
        sessions().insert(handle, Session::start(descriptor, client));
        handle
    })
}

/// 0 opening, 1 ready, 2 ended, 3 failed; -1 for an unknown handle.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_state(_env: Env, _class: Class, handle: i64) -> i32 {
    guarded(-1, || sessions().get(&handle).map_or(-1, |s| s.state() as i32))
}

/// Layout (40 bytes): duration_us i64 @0, frame_rate f64 @8, width i32 @16, height i32 @20, has_video i32 @24,
/// has_audio i32 @28, seekable i32 @32, hardware i32 @36.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_info(_env: Env, _class: Class, handle: i64, out: i64) -> i32 {
    guarded(-1, || {
        let sessions = sessions();
        let Some(session) = sessions.get(&handle) else { return -1 };
        let info = session.info();
        // SAFETY: Java passes 40 writable bytes at `out`.
        unsafe {
            put(out, 0, info.duration_us);
            put(out, 8, info.frame_rate);
            put(out, 16, info.width);
            put(out, 20, info.height);
            put(out, 24, info.has_video as i32);
            put(out, 28, info.has_audio as i32);
            put(out, 32, info.seekable as i32);
            put(out, 36, info.hardware as i32);
        }
        0
    })
}

/// Picks the frame due at `target_us`. Returns 1 and writes its description when the picture changes, 0 when
/// the previous picture stays, -1 for an unknown handle.
///
/// Layout (72 bytes): pts_us i64 @0, pixel format i32 @8 (1 I420, 2 NV12), width i32 @12, height i32 @16,
/// full_range i32 @20, bt709 i32 @24, plane addresses i64 @32/@40/@48, strides i32 @56/@60/@64.
/// Plane memory stays valid until the next acquireFrame, seek or close of this session.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_acquireFrame(
    _env: Env, _class: Class, handle: i64, target_us: i64, out: i64,
) -> i32 {
    guarded(-1, || {
        let sessions = sessions();
        let Some(session) = sessions.get(&handle) else { return -1 };
        let Some(frame) = session.acquire_frame(target_us) else { return 0 };
        // SAFETY: Java passes 72 writable bytes at `out`.
        unsafe {
            put(out, 0, frame.pts_us);
            put(out, 8, frame.pix_format);
            put(out, 12, frame.width);
            put(out, 16, frame.height);
            put(out, 20, frame.full_range);
            put(out, 24, frame.bt709);
            put(out, 28, 0i32);
            for plane in 0..3 {
                put(out, 32 + plane * 8, frame.planes[plane] as i64);
                put(out, 56 + plane * 4, frame.strides[plane]);
            }
        }
        1
    })
}

/// Copies up to `max_frames` interleaved 16-bit frames to `dst`; writes the first frame's timestamp (or
/// i64::MIN) at `pts_out`. Returns frames copied, or -1 for an unknown handle.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_readAudio(
    _env: Env, _class: Class, handle: i64, dst: i64, max_frames: i32, pts_out: i64,
) -> i32 {
    guarded(-1, || {
        let sessions = sessions();
        let Some(session) = sessions.get(&handle) else { return -1 };
        if dst == 0 || max_frames <= 0 {
            return 0;
        }
        let samples = max_frames as usize * session.audio_channels();
        // SAFETY: Java passes room for `max_frames` frames of the session's channel count at `dst`.
        let out = unsafe { std::slice::from_raw_parts_mut(dst as *mut i16, samples) };
        let (frames, pts) = session.read_audio(out);
        if pts_out != 0 {
            // SAFETY: Java passes 8 writable bytes at `pts_out`.
            unsafe { put(pts_out, 0, pts.unwrap_or(i64::MIN)) };
        }
        frames as i32
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_seek(_env: Env, _class: Class, handle: i64, target_us: i64) -> i32 {
    guarded(-1, || sessions().get(&handle).map_or(-1, |s| {
        s.seek(target_us);
        0
    }))
}

/// Layout (32 bytes): frames_decoded i64 @0, frames_dropped i64 @8, queued_frames i32 @16, queued_packets i32 @20,
/// buffered_audio_ms i64 @24.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_stats(_env: Env, _class: Class, handle: i64, out: i64) -> i32 {
    guarded(-1, || {
        let sessions = sessions();
        let Some(session) = sessions.get(&handle) else { return -1 };
        let stats = session.stats();
        // SAFETY: Java passes 32 writable bytes at `out`.
        unsafe {
            put(out, 0, stats.frames_decoded as i64);
            put(out, 8, stats.frames_dropped as i64);
            put(out, 16, stats.queued_frames as i32);
            put(out, 20, stats.queued_packets as i32);
            put(out, 24, stats.buffered_audio_ms as i64);
        }
        0
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_error(
    _env: Env, _class: Class, handle: i64, dst: i64, capacity: i32,
) -> i32 {
    guarded(0, || sessions().get(&handle).map_or(0, |s| write_text(&s.error(), dst, capacity)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_kill(_env: Env, _class: Class, handle: i64) {
    guarded((), || {
        if let Some(session) = sessions().get(&handle) {
            session.kill();
        }
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_close(_env: Env, _class: Class, handle: i64) {
    guarded((), || {
        let session = sessions().remove(&handle);
        if let Some(session) = session {
            session.close();
        }
    });
}

/// Performs one blocking HTTP request described by UTF-8 JSON
/// (`{method, url, headers, body?, net}`). Returns a response handle, or 0 with a message in `err`.
/// Read it with httpStatus/httpBodyLength/httpBodyCopy and release it with httpFree.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_httpFetch(
    _env: Env, _class: Class, json: i64, json_len: i32, err: i64, err_capacity: i32,
) -> i64 {
    guarded(0, || {
        if json == 0 || json_len <= 0 {
            return 0;
        }
        // SAFETY: Java passes `json_len` readable bytes at `json`.
        let bytes = unsafe { std::slice::from_raw_parts(json as *const u8, json_len as usize) };
        let request: FetchRequest = match serde_json::from_slice(bytes) {
            Ok(request) => request,
            Err(e) => {
                write_text(&format!("bad request: {e}"), err, err_capacity);
                return 0;
            }
        };
        let client = match client_for(&request.net) {
            Ok(client) => client,
            Err(message) => {
                write_text(&message, err, err_capacity);
                return 0;
            }
        };
        let headers: Vec<(String, String)> = request.headers.into_iter().collect();
        match client.fetch(&request.method, &request.url, &headers, request.body.as_deref().map(str::as_bytes), MAX_FETCH_BYTES) {
            Ok(response) => {
                let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
                responses().insert(handle, response);
                handle
            }
            Err(e) => {
                write_text(&e.to_string(), err, err_capacity);
                0
            }
        }
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_httpStatus(_env: Env, _class: Class, handle: i64) -> i32 {
    guarded(-1, || responses().get(&handle).map_or(-1, |r| r.status as i32))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_httpBodyLength(_env: Env, _class: Class, handle: i64) -> i32 {
    guarded(-1, || responses().get(&handle).map_or(-1, |r| r.body.len() as i32))
}

/// Copies the body (up to `capacity` bytes); returns bytes copied.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_httpBodyCopy(
    _env: Env, _class: Class, handle: i64, dst: i64, capacity: i32,
) -> i32 {
    guarded(-1, || {
        let responses = responses();
        let Some(response) = responses.get(&handle) else { return -1 };
        if dst == 0 || capacity <= 0 {
            return 0;
        }
        let len = response.body.len().min(capacity as usize);
        // SAFETY: Java passes `capacity` writable bytes at `dst`.
        unsafe { std::ptr::copy_nonoverlapping(response.body.as_ptr(), dst as *mut u8, len) };
        len as i32
    })
}

/// Writes the final URL after redirects; returns its length.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_httpFinalUrl(
    _env: Env, _class: Class, handle: i64, dst: i64, capacity: i32,
) -> i32 {
    guarded(-1, || responses().get(&handle).map_or(-1, |r| write_text(&r.final_url, dst, capacity)))
}

/// Writes the Content-Type header; returns its length.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_httpContentType(
    _env: Env, _class: Class, handle: i64, dst: i64, capacity: i32,
) -> i32 {
    guarded(-1, || responses().get(&handle).map_or(-1, |r| write_text(&r.content_type, dst, capacity)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_sawiq_collins_client_media_NativeMedia_httpFree(_env: Env, _class: Class, handle: i64) {
    guarded((), || {
        responses().remove(&handle);
    });
}
