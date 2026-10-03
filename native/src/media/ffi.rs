//! Raw bindings to `csrc/cav.h`. Only `media` wraps these; nothing else calls them.

use std::ffi::{c_char, c_int, c_void};

pub const CAV_OK: c_int = 0;
pub const CAV_EOF: c_int = 1;
pub const CAV_AGAIN: c_int = 2;
pub const CAV_ERROR: c_int = -1;
pub const CAV_INTERRUPTED: c_int = -2;
pub const CAV_UNSUPPORTED: c_int = -3;

pub const CAV_NO_PTS: i64 = i64::MIN;
pub const CAV_SEEK_SIZE: c_int = 0x10000;

pub const CAV_PIX_I420: c_int = 1;
pub const CAV_PIX_NV12: c_int = 2;
pub const CAV_PIX_RGBA: c_int = 3;

#[repr(C)]
pub struct CavIo {
    pub opaque: *mut c_void,
    pub open: unsafe extern "C" fn(opaque: *mut c_void, url: *const c_char) -> *mut c_void,
    pub read: unsafe extern "C" fn(stream: *mut c_void, buf: *mut u8, size: c_int) -> c_int,
    pub seek: unsafe extern "C" fn(stream: *mut c_void, offset: i64, whence: c_int) -> i64,
    pub close: unsafe extern "C" fn(stream: *mut c_void),
    pub interrupted: unsafe extern "C" fn(opaque: *mut c_void) -> c_int,
}

#[repr(C)]
#[derive(Clone, Copy, Debug)]
pub struct CavStreamInfo {
    pub video_index: c_int,
    pub audio_index: c_int,
    pub width: c_int,
    pub height: c_int,
    pub duration_us: i64,
    pub frame_rate: f64,
    pub seekable: c_int,
    pub video_codec: [c_char; 32],
}

#[repr(C)]
#[derive(Clone, Copy, Debug)]
pub struct CavFrameInfo {
    pub pix_format: c_int,
    pub width: c_int,
    pub height: c_int,
    pub pts_us: i64,
    pub full_range: c_int,
    pub bt709: c_int,
    pub planes: [*const u8; 3],
    pub strides: [c_int; 3],
}

impl CavStreamInfo {
    pub fn empty() -> Self {
        CavStreamInfo { video_index: -1, audio_index: -1, width: 0, height: 0, duration_us: 0, frame_rate: 0.0, seekable: 0,
                        video_codec: [0; 32] }
    }

    pub fn codec_name(&self) -> String {
        // SAFETY: cav writes a NUL-terminated name into the fixed buffer; an untouched buffer is all zeros.
        unsafe { std::ffi::CStr::from_ptr(self.video_codec.as_ptr()) }.to_string_lossy().into_owned()
    }
}

#[repr(C)]
pub struct CavInput {
    _private: [u8; 0],
}

#[repr(C)]
pub struct CavPacket {
    _private: [u8; 0],
}

#[repr(C)]
pub struct CavVdec {
    _private: [u8; 0],
}

#[repr(C)]
pub struct CavAdec {
    _private: [u8; 0],
}

#[repr(C)]
pub struct CavFrame {
    _private: [u8; 0],
}

unsafe extern "C" {
    pub fn cav_init();
    pub fn cav_version() -> *const c_char;

    pub fn cav_input_open(io: *const CavIo, url: *const c_char, format_name: *const c_char, out: *mut *mut CavInput,
                          err: *mut c_char, err_len: c_int) -> c_int;
    pub fn cav_input_info(input: *const CavInput, info: *mut CavStreamInfo);
    pub fn cav_input_read(input: *mut CavInput, out: *mut *mut CavPacket) -> c_int;
    pub fn cav_input_seek(input: *mut CavInput, target_us: i64) -> c_int;
    pub fn cav_input_close(input: *mut CavInput);

    pub fn cav_packet_stream(pkt: *const CavPacket) -> c_int;
    pub fn cav_packet_pts_us(pkt: *const CavPacket) -> i64;
    pub fn cav_packet_is_key(pkt: *const CavPacket) -> c_int;
    pub fn cav_packet_size(pkt: *const CavPacket) -> c_int;
    pub fn cav_packet_free(pkt: *mut CavPacket);

    pub fn cav_hw_device_create() -> *mut c_void;
    pub fn cav_hw_device_release(device: *mut c_void);
    pub fn cav_vdec_open(input: *const CavInput, stream: c_int, hw_device: *mut c_void, out: *mut *mut CavVdec, hw_used: *mut c_int,
                         err: *mut c_char, err_len: c_int) -> c_int;
    pub fn cav_vdec_send(dec: *mut CavVdec, pkt: *const CavPacket) -> c_int;
    pub fn cav_vdec_receive(dec: *mut CavVdec, out: *mut *mut CavFrame) -> c_int;
    pub fn cav_vdec_flush(dec: *mut CavVdec);
    pub fn cav_vdec_close(dec: *mut CavVdec);

    pub fn cav_frame_info_get(frame: *const CavFrame, info: *mut CavFrameInfo);
    pub fn cav_frame_free(frame: *mut CavFrame);
    pub fn cav_vdec_convert_rgba(dec: *mut CavVdec, src: *const CavFrame, width: c_int, height: c_int, out: *mut *mut CavFrame) -> c_int;

    pub fn cav_adec_open(input: *const CavInput, stream: c_int, out_rate: c_int, out_channels: c_int, out: *mut *mut CavAdec,
                         err: *mut c_char, err_len: c_int) -> c_int;
    pub fn cav_adec_send(dec: *mut CavAdec, pkt: *const CavPacket) -> c_int;
    pub fn cav_adec_receive(dec: *mut CavAdec, samples: *mut *const i16, frames: *mut c_int, pts_us: *mut i64) -> c_int;
    pub fn cav_adec_flush(dec: *mut CavAdec);
    pub fn cav_adec_close(dec: *mut CavAdec);
}
