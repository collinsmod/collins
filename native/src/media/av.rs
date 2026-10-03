//! Safe owners for the C handles in `cav`. Each wrapper frees its handle exactly once in `Drop`.

use std::ffi::{CString, c_char, c_int};
use std::ptr;

use super::ffi::*;
use super::io::IoContext;

#[derive(Debug)]
pub enum MediaError {
    Unsupported(String),
    Interrupted,
    Failed(String),
}

impl std::fmt::Display for MediaError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            MediaError::Unsupported(m) => write!(f, "unsupported: {m}"),
            MediaError::Interrupted => write!(f, "interrupted"),
            MediaError::Failed(m) => write!(f, "{m}"),
        }
    }
}

const ERR_LEN: usize = 256;

fn error_from(code: c_int, buf: &[c_char]) -> MediaError {
    // SAFETY: cav always NUL-terminates what it writes; an untouched buffer is all zeros.
    let message = unsafe { std::ffi::CStr::from_ptr(buf.as_ptr()) }.to_string_lossy().into_owned();
    match code {
        CAV_INTERRUPTED => MediaError::Interrupted,
        CAV_UNSUPPORTED => MediaError::Unsupported(message),
        _ => MediaError::Failed(if message.is_empty() { "media error".into() } else { message }),
    }
}

pub enum Step<T> {
    Item(T),
    Again,
    Eof,
}

/// An opened demuxer plus the I/O state its callbacks point into.
pub struct Input {
    raw: *mut CavInput,
    _callbacks: Box<CavIo>,
    _context: Box<IoContext>,
    info: CavStreamInfo,
}

// SAFETY: an Input is used by one thread at a time; libav contexts are not tied to the creating thread.
unsafe impl Send for Input {}

impl Input {
    /// `format` forces a demuxer (for example `hls`) when the resolver knows it; None lets libav probe.
    pub fn open(url: &str, format: Option<&str>, context: IoContext) -> Result<Input, MediaError> {
        let context = Box::new(context);
        let callbacks = Box::new(context.callbacks());
        let url = CString::new(url).map_err(|_| MediaError::Failed("URL contains NUL".into()))?;
        let format = format.map(CString::new).transpose().map_err(|_| MediaError::Failed("format contains NUL".into()))?;
        let format_ptr = format.as_ref().map_or(ptr::null(), |f| f.as_ptr());
        let mut raw = ptr::null_mut();
        let mut err = [0 as c_char; ERR_LEN];
        // SAFETY: callbacks and context are boxed and stored in the returned Input, so they outlive `raw`.
        let code = unsafe { cav_input_open(&*callbacks, url.as_ptr(), format_ptr, &mut raw, err.as_mut_ptr(), ERR_LEN as c_int) };
        if code != CAV_OK {
            return Err(error_from(code, &err));
        }
        let mut info = CavStreamInfo::empty();
        // SAFETY: raw is a valid input after a successful open.
        unsafe { cav_input_info(raw, &mut info) };
        Ok(Input { raw, _callbacks: callbacks, _context: context, info })
    }

    pub fn info(&self) -> CavStreamInfo {
        self.info
    }

    pub fn read(&mut self) -> Result<Step<Packet>, MediaError> {
        let mut packet = ptr::null_mut();
        // SAFETY: self.raw is valid while self lives.
        match unsafe { cav_input_read(self.raw, &mut packet) } {
            CAV_OK => Ok(Step::Item(Packet { raw: packet })),
            CAV_EOF => Ok(Step::Eof),
            CAV_AGAIN => Ok(Step::Again),
            CAV_INTERRUPTED => Err(MediaError::Interrupted),
            _ => Err(MediaError::Failed("read failed".into())),
        }
    }

    pub fn seek(&mut self, target_us: i64) -> Result<(), MediaError> {
        // SAFETY: self.raw is valid while self lives.
        match unsafe { cav_input_seek(self.raw, target_us) } {
            CAV_OK => Ok(()),
            CAV_INTERRUPTED => Err(MediaError::Interrupted),
            _ => Err(MediaError::Failed("seek failed".into())),
        }
    }
}

impl Drop for Input {
    fn drop(&mut self) {
        // SAFETY: closed exactly once; the boxed callbacks are dropped after this.
        unsafe { cav_input_close(self.raw) };
    }
}

pub struct Packet {
    raw: *mut CavPacket,
}

// SAFETY: packets are plain reference-counted buffers.
unsafe impl Send for Packet {}

impl Packet {
    pub fn stream(&self) -> i32 {
        // SAFETY: raw is valid while self lives.
        unsafe { cav_packet_stream(self.raw) }
    }

    pub fn pts_us(&self) -> Option<i64> {
        // SAFETY: as above.
        let pts = unsafe { cav_packet_pts_us(self.raw) };
        (pts != CAV_NO_PTS).then_some(pts)
    }

    pub fn is_key(&self) -> bool {
        // SAFETY: as above.
        unsafe { cav_packet_is_key(self.raw) != 0 }
    }

    pub fn size(&self) -> usize {
        // SAFETY: as above.
        unsafe { cav_packet_size(self.raw) }.max(0) as usize
    }
}

impl Drop for Packet {
    fn drop(&mut self) {
        // SAFETY: freed exactly once.
        unsafe { cav_packet_free(self.raw) };
    }
}

pub struct VideoDecoder {
    raw: *mut CavVdec,
    hardware: bool,
}

// SAFETY: a decoder is driven by one thread at a time.
unsafe impl Send for VideoDecoder {}

impl VideoDecoder {
    pub fn open(input: &Input, stream: i32, device: Option<&super::hw::HwDevice>) -> Result<VideoDecoder, MediaError> {
        let mut raw = ptr::null_mut();
        let mut hw_used = 0;
        let mut err = [0 as c_char; ERR_LEN];
        let device = device.map_or(ptr::null_mut(), super::hw::HwDevice::as_ptr);
        // SAFETY: input.raw is valid; device is null or a live shared device; err has ERR_LEN bytes.
        let code = unsafe { cav_vdec_open(input.raw, stream, device, &mut raw, &mut hw_used, err.as_mut_ptr(), ERR_LEN as c_int) };
        if code != CAV_OK {
            return Err(error_from(code, &err));
        }
        Ok(VideoDecoder { raw, hardware: hw_used != 0 })
    }

    pub fn is_hardware(&self) -> bool {
        self.hardware
    }

    /// Sends a packet, or drains the decoder when `packet` is None.
    pub fn send(&mut self, packet: Option<&Packet>) -> Result<bool, MediaError> {
        let raw = packet.map_or(ptr::null(), |p| p.raw as *const CavPacket);
        // SAFETY: both pointers are valid or null.
        match unsafe { cav_vdec_send(self.raw, raw) } {
            CAV_OK => Ok(true),
            CAV_AGAIN => Ok(false),
            CAV_EOF => Ok(true),
            _ => Err(MediaError::Failed("video decode failed".into())),
        }
    }

    pub fn receive(&mut self) -> Result<Step<Frame>, MediaError> {
        let mut frame = ptr::null_mut();
        // SAFETY: self.raw is valid.
        match unsafe { cav_vdec_receive(self.raw, &mut frame) } {
            CAV_OK => Ok(Step::Item(Frame { raw: frame })),
            CAV_AGAIN => Ok(Step::Again),
            CAV_EOF => Ok(Step::Eof),
            _ => Err(MediaError::Failed("video frame failed".into())),
        }
    }

    pub fn flush(&mut self) {
        // SAFETY: self.raw is valid.
        unsafe { cav_vdec_flush(self.raw) };
    }

    /// Converts `frame` to tightly sized RGBA using this decoder's cached scaler.
    pub fn to_rgba(&mut self, frame: &Frame, width: i32, height: i32) -> Result<Frame, MediaError> {
        let mut out = ptr::null_mut();
        // SAFETY: both handles are valid; the result is a new frame owned by the caller.
        match unsafe { cav_vdec_convert_rgba(self.raw, frame.raw, width, height, &mut out) } {
            CAV_OK => Ok(Frame { raw: out }),
            _ => Err(MediaError::Failed("RGBA conversion failed".into())),
        }
    }
}

impl Drop for VideoDecoder {
    fn drop(&mut self) {
        // SAFETY: closed exactly once.
        unsafe { cav_vdec_close(self.raw) };
    }
}

/// A decoded picture. Plane pointers stay valid until the frame is dropped.
pub struct Frame {
    raw: *mut CavFrame,
}

// SAFETY: frames are immutable reference-counted buffers once decoded.
unsafe impl Send for Frame {}

impl Frame {
    pub fn info(&self) -> CavFrameInfo {
        let mut info = CavFrameInfo {
            pix_format: 0,
            width: 0,
            height: 0,
            pts_us: CAV_NO_PTS,
            full_range: 0,
            bt709: 0,
            planes: [ptr::null(); 3],
            strides: [0; 3],
        };
        // SAFETY: raw is valid while self lives.
        unsafe { cav_frame_info_get(self.raw, &mut info) };
        info
    }

    pub fn pts_us(&self) -> Option<i64> {
        let pts = self.info().pts_us;
        (pts != CAV_NO_PTS).then_some(pts)
    }
}

impl Drop for Frame {
    fn drop(&mut self) {
        // SAFETY: freed exactly once.
        unsafe { cav_frame_free(self.raw) };
    }
}

pub struct AudioDecoder {
    raw: *mut CavAdec,
    channels: usize,
}

// SAFETY: a decoder is driven by one thread at a time.
unsafe impl Send for AudioDecoder {}

impl AudioDecoder {
    pub fn open(input: &Input, stream: i32, rate: i32, channels: i32) -> Result<AudioDecoder, MediaError> {
        let mut raw = ptr::null_mut();
        let mut err = [0 as c_char; ERR_LEN];
        // SAFETY: input.raw is valid; err has ERR_LEN bytes.
        let code = unsafe { cav_adec_open(input.raw, stream, rate, channels, &mut raw, err.as_mut_ptr(), ERR_LEN as c_int) };
        if code != CAV_OK {
            return Err(error_from(code, &err));
        }
        Ok(AudioDecoder { raw, channels: channels as usize })
    }

    pub fn send(&mut self, packet: Option<&Packet>) -> Result<bool, MediaError> {
        let raw = packet.map_or(ptr::null(), |p| p.raw as *const CavPacket);
        // SAFETY: both pointers are valid or null.
        match unsafe { cav_adec_send(self.raw, raw) } {
            CAV_OK | CAV_EOF => Ok(true),
            CAV_AGAIN => Ok(false),
            _ => Err(MediaError::Failed("audio decode failed".into())),
        }
    }

    /// Calls `sink` with each decoded chunk until the decoder needs more input.
    pub fn drain_into(&mut self, mut sink: impl FnMut(&[i16], Option<i64>)) -> Result<bool, MediaError> {
        loop {
            let mut samples = ptr::null();
            let mut frames = 0;
            let mut pts = CAV_NO_PTS;
            // SAFETY: self.raw is valid; samples stays valid until the next call.
            match unsafe { cav_adec_receive(self.raw, &mut samples, &mut frames, &mut pts) } {
                CAV_OK => {
                    // SAFETY: cav returns `frames` interleaved frames; the caller knows the channel count.
                    let slice = unsafe { std::slice::from_raw_parts(samples, frames as usize * self.channels) };
                    sink(slice, (pts != CAV_NO_PTS).then_some(pts));
                }
                CAV_AGAIN => return Ok(true),
                CAV_EOF => return Ok(false),
                _ => return Err(MediaError::Failed("audio frame failed".into())),
            }
        }
    }

    pub fn flush(&mut self) {
        // SAFETY: self.raw is valid.
        unsafe { cav_adec_flush(self.raw) };
    }
}

impl Drop for AudioDecoder {
    fn drop(&mut self) {
        // SAFETY: closed exactly once.
        unsafe { cav_adec_close(self.raw) };
    }
}
