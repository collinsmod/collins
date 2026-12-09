//! libav access: byte sources, demuxing and decoding.

pub mod av;
pub mod ffi;
pub mod hw;
pub mod io;
mod twitch_ads;

/// Initialises libav logging once per process.
pub fn init() {
    static ONCE: std::sync::Once = std::sync::Once::new();
    // SAFETY: cav_init only sets the libav log level.
    ONCE.call_once(|| unsafe { ffi::cav_init() });
}

pub fn libav_version() -> String {
    init();
    // SAFETY: cav_version returns a static NUL-terminated string.
    unsafe { std::ffi::CStr::from_ptr(ffi::cav_version()) }.to_string_lossy().into_owned()
}
