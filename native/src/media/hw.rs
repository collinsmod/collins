//! The process-wide hardware decode device, created on first use and shared by every decoder.

use std::ffi::c_void;
use std::sync::OnceLock;

use super::ffi;

pub struct HwDevice(*mut c_void);

// SAFETY: libav hardware device contexts are reference counted and safe to share between threads.
unsafe impl Send for HwDevice {}
// SAFETY: see above; the device is only read after creation.
unsafe impl Sync for HwDevice {}

impl HwDevice {
    pub fn as_ptr(&self) -> *mut c_void {
        self.0
    }
}

impl Drop for HwDevice {
    fn drop(&mut self) {
        // SAFETY: the pointer came from cav_hw_device_create and is released once.
        unsafe { ffi::cav_hw_device_release(self.0) };
    }
}

static DEVICE: OnceLock<Option<HwDevice>> = OnceLock::new();

/// The shared device, or None when the platform has no usable hardware decoder.
pub fn shared_device() -> Option<&'static HwDevice> {
    DEVICE
        .get_or_init(|| {
            super::init();
            // SAFETY: plain constructor; returns null on failure.
            let raw = unsafe { ffi::cav_hw_device_create() };
            if raw.is_null() {
                log::info!("No hardware video decoder available; using software decoding");
                None
            } else {
                Some(HwDevice(raw))
            }
        })
        .as_ref()
}

/// Hardware decoding pays off only where software decoding gets expensive: above 1080p and for HEVC/AV1.
/// Below that, software decoding is faster than copying frames back from the GPU and starts instantly.
pub fn worth_using(codec: &str, width: i32, height: i32) -> bool {
    let large = (width as i64) * (height as i64) > 1920 * 1088;
    let heavy_codec = matches!(codec, "hevc" | "av1");
    large || heavy_codec
}
