//! What Java asks the engine to play, as JSON.

use std::collections::BTreeMap;

use serde::Deserialize;

use crate::net::NetConfig;

#[derive(Clone, Debug, Deserialize)]
pub struct TrackSource {
    pub url: String,
    #[serde(default)]
    pub headers: BTreeMap<String, String>,
    /// Demuxer hint such as `hls`, for URLs without a telling extension.
    #[serde(default)]
    pub format: Option<String>,
}

impl TrackSource {
    pub fn header_list(&self) -> Vec<(String, String)> {
        self.headers.iter().map(|(k, v)| (k.clone(), v.clone())).collect()
    }
}

/// One playback request. `video` is the main input (it may carry audio too); `audio` is a separate input,
/// as YouTube serves adaptive video and audio from different URLs.
#[derive(Clone, Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Descriptor {
    pub video: Option<TrackSource>,
    pub audio: Option<TrackSource>,
    #[serde(default)]
    pub start_us: i64,
    /// `auto` (hardware where it pays off), `always` or `never`.
    #[serde(default)]
    pub hw_decode: HwDecode,
    /// 1 for positional world audio (OpenAL only spatializes mono), 2 for fullscreen.
    #[serde(default = "default_channels")]
    pub audio_channels: u8,
    #[serde(default = "default_rate")]
    pub audio_rate: u32,
    #[serde(default)]
    pub net: NetConfig,
    #[serde(default)]
    pub allow_files: bool,
    /// When set, frames are delivered as RGBA scaled to fit inside this box (aspect kept, even sizes).
    #[serde(default)]
    pub rgba: Option<RgbaOutput>,
}

#[derive(Clone, Copy, Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RgbaOutput {
    pub max_width: i32,
    pub max_height: i32,
}

impl RgbaOutput {
    /// Largest even size inside the box with the source's aspect ratio; never upscales.
    pub fn fit(&self, width: i32, height: i32) -> (i32, i32) {
        if width <= 0 || height <= 0 {
            return (2, 2);
        }
        let scale = (self.max_width as f64 / width as f64).min(self.max_height as f64 / height as f64).min(1.0);
        let even = |v: f64| ((v as i32) & !1).max(2);
        (even(width as f64 * scale), even(height as f64 * scale))
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum HwDecode {
    #[default]
    Auto,
    Always,
    Never,
}

fn default_channels() -> u8 {
    1
}

fn default_rate() -> u32 {
    48_000
}

impl Descriptor {
    pub fn parse(json: &[u8]) -> Result<Descriptor, String> {
        let descriptor: Descriptor = serde_json::from_slice(json).map_err(|e| format!("bad descriptor: {e}"))?;
        if descriptor.video.is_none() && descriptor.audio.is_none() {
            return Err("descriptor has no source".into());
        }
        if !(1..=2).contains(&descriptor.audio_channels) || !(8_000..=192_000).contains(&descriptor.audio_rate) {
            return Err("unsupported audio output format".into());
        }
        Ok(descriptor)
    }

    /// The input opened first: video when present, otherwise the audio-only source.
    pub fn main_source(&self) -> &TrackSource {
        self.video.as_ref().or(self.audio.as_ref()).expect("validated in parse")
    }

    pub fn separate_audio(&self) -> Option<&TrackSource> {
        self.video.as_ref().and(self.audio.as_ref())
    }
}
