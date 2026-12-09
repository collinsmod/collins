//! End-to-end session tests on short clips generated with the ffmpeg CLI from the development FFmpeg build.
//! Skipped (with a note) when that binary is not available.

use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::Arc;
use std::time::{Duration, Instant};

use collins_media::net::{HttpClient, NetConfig};
use collins_media::session::{Descriptor, STATE_ENDED, STATE_FAILED, STATE_OPENING, Session};

fn ffmpeg() -> Option<PathBuf> {
    let candidate = Path::new(env!("CARGO_MANIFEST_DIR")).join(".deps/ffmpeg-win64/bin/ffmpeg.exe");
    if candidate.exists() {
        return Some(candidate);
    }
    Command::new("ffmpeg").arg("-version").output().ok().map(|_| PathBuf::from("ffmpeg"))
}

/// 4 s of 320x240 VP9 at 25 fps with a 48 kHz Opus tone and a keyframe every second.
fn clip() -> Option<PathBuf> {
    let ffmpeg = ffmpeg()?;
    let path = std::env::temp_dir().join("collins-test-clip.webm");
    if path.exists() {
        return Some(path);
    }
    let status = Command::new(ffmpeg)
        .args(["-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "testsrc2=size=320x240:rate=25",
               "-f", "lavfi", "-i", "sine=frequency=500:sample_rate=48000", "-t", "4", "-c:v", "libvpx-vp9",
               "-deadline", "realtime", "-cpu-used", "8", "-g", "25", "-c:a", "libopus"])
        .arg(&path)
        .status()
        .ok()?;
    status.success().then_some(path)
}

fn start(path: &Path, extra: serde_json::Value) -> Session {
    let mut json = serde_json::json!({
        "video": { "url": format!("file:{}", path.display()) },
        "allowFiles": true,
        "audioChannels": 1
    });
    if let (Some(base), Some(extra)) = (json.as_object_mut(), extra.as_object()) {
        base.extend(extra.clone());
    }
    let descriptor = Descriptor::parse(json.to_string().as_bytes()).unwrap();
    Session::start(descriptor, Arc::new(HttpClient::new(NetConfig::default()).unwrap()))
}

fn wait_ready(session: &Session) {
    let started = Instant::now();
    while session.state() == STATE_OPENING {
        assert!(started.elapsed() < Duration::from_secs(10), "session never became ready");
        std::thread::sleep(Duration::from_millis(5));
    }
    assert_ne!(session.state(), STATE_FAILED, "failed: {}", session.error());
}

#[test]
fn plays_video_and_audio_to_the_end() {
    let Some(path) = clip() else { return eprintln!("ffmpeg not available, skipping") };
    let session = start(&path, serde_json::json!({}));
    wait_ready(&session);
    let info = session.info();
    assert_eq!((info.width, info.height), (320, 240));
    assert!(info.has_audio && info.has_video);
    assert!((3_900_000..=4_100_000).contains(&info.duration_us));

    let mut audio = vec![0i16; 4800];
    let mut audio_frames = 0;
    let mut last_pts = -1;
    let started = Instant::now();
    while session.state() != STATE_ENDED {
        assert!(started.elapsed() < Duration::from_secs(20), "never ended");
        if let Some(frame) = session.acquire_frame(i64::MAX) {
            assert!(frame.pts_us > last_pts, "frames must arrive in order");
            last_pts = frame.pts_us;
        }
        audio_frames += session.read_audio(&mut audio).0;
        std::thread::sleep(Duration::from_millis(1));
    }
    assert!(last_pts >= 3_800_000, "last frame at {last_pts}");
    let seconds = audio_frames as f64 / 48_000.0;
    assert!((3.8..=4.2).contains(&seconds), "got {seconds} s of audio");
    session.close();
}

#[test]
fn seek_lands_on_target_for_video_and_audio() {
    let Some(path) = clip() else { return eprintln!("ffmpeg not available, skipping") };
    let session = start(&path, serde_json::json!({}));
    wait_ready(&session);
    session.seek(2_500_000);
    let started = Instant::now();
    let frame = loop {
        if let Some(frame) = session.acquire_frame(2_500_000) {
            break frame;
        }
        assert!(started.elapsed() < Duration::from_secs(5), "no frame after seek");
        std::thread::sleep(Duration::from_millis(2));
    };
    assert!((2_480_000..2_560_000).contains(&frame.pts_us), "frame at {}", frame.pts_us);

    let mut audio = vec![0i16; 480];
    let audio_pts = loop {
        let (frames, pts) = session.read_audio(&mut audio);
        if frames > 0 {
            break pts.unwrap();
        }
        assert!(started.elapsed() < Duration::from_secs(5), "no audio after seek");
        std::thread::sleep(Duration::from_millis(2));
    };
    assert!((2_480_000..2_560_000).contains(&audio_pts), "audio at {audio_pts}");
    session.close();
}

#[test]
fn starts_at_the_requested_position() {
    let Some(path) = clip() else { return eprintln!("ffmpeg not available, skipping") };
    let session = start(&path, serde_json::json!({ "startUs": 3_000_000 }));
    wait_ready(&session);
    let frame = session.acquire_frame(0).expect("first frame is shown immediately");
    assert!(frame.pts_us >= 3_000_000, "frame at {}", frame.pts_us);
    session.close();
}

#[test]
fn starting_past_the_end_shows_the_last_frame_and_ends() {
    let Some(path) = clip() else { return eprintln!("ffmpeg not available, skipping") };
    let session = start(&path, serde_json::json!({ "startUs": 60_000_000 }));
    let started = Instant::now();
    let mut last_pts = None;
    while session.state() != STATE_ENDED {
        assert!(started.elapsed() < Duration::from_secs(10), "stuck in state {}", session.state());
        assert_ne!(session.state(), STATE_FAILED, "failed: {}", session.error());
        if let Some(frame) = session.acquire_frame(i64::MAX) {
            last_pts = Some(frame.pts_us);
        }
        std::thread::sleep(Duration::from_millis(5));
    }
    let last_pts = last_pts.expect("the final frame is shown");
    assert!(last_pts >= 3_800_000, "last frame at {last_pts}");
    assert!(session.info().duration_us > 0);
    session.close();
}

#[test]
fn missing_file_fails_cleanly() {
    let session = start(Path::new("C:/definitely/missing.webm"), serde_json::json!({}));
    let started = Instant::now();
    while session.state() == STATE_OPENING && started.elapsed() < Duration::from_secs(5) {
        std::thread::sleep(Duration::from_millis(5));
    }
    assert_eq!(session.state(), STATE_FAILED);
    assert!(!session.error().is_empty());
    session.close();
}

#[test]
fn local_files_are_refused_unless_allowed() {
    let Some(path) = clip() else { return eprintln!("ffmpeg not available, skipping") };
    let session = start(&path, serde_json::json!({ "allowFiles": false }));
    let started = Instant::now();
    while session.state() == STATE_OPENING && started.elapsed() < Duration::from_secs(5) {
        std::thread::sleep(Duration::from_millis(5));
    }
    assert_eq!(session.state(), STATE_FAILED);
    session.close();
}

#[test]
fn rgba_output_is_scaled_into_the_box() {
    let Some(path) = clip() else { return eprintln!("ffmpeg not available, skipping") };
    let session = start(&path, serde_json::json!({ "rgba": { "maxWidth": 160, "maxHeight": 160 } }));
    wait_ready(&session);
    let frame = session.acquire_frame(0).expect("first frame");
    assert_eq!(frame.pix_format, collins_media::media::ffi::CAV_PIX_RGBA);
    assert_eq!((frame.width, frame.height), (160, 120));
    assert!(frame.strides[0] >= 160 * 4);
    // SAFETY: the plane holds at least one row of `strides[0]` bytes while the frame is presented.
    let first_pixel = unsafe { std::slice::from_raw_parts(frame.planes[0], 4) };
    assert_eq!(first_pixel[3], 255, "alpha must be opaque");
    session.close();
}

/// With the whole clip queued (nothing is read while nobody plays), a forward seek is served from memory and
/// both picture and sound continue from the target.
#[test]
fn forward_seek_inside_the_buffer_keeps_playing_from_the_target() {
    let Some(path) = clip() else { return eprintln!("ffmpeg not available, skipping") };
    let session = start(&path, serde_json::json!({}));
    wait_ready(&session);
    std::thread::sleep(Duration::from_millis(400));

    session.seek(2_500_000);

    let mut audio = vec![0i16; 4800];
    let started = Instant::now();
    let frame = loop {
        assert!(started.elapsed() < Duration::from_secs(5), "no frame after the seek");
        if let Some(frame) = session.acquire_frame(i64::MAX) {
            break frame;
        }
        std::thread::sleep(Duration::from_millis(2));
    };
    assert!((2_400_000..2_700_000).contains(&frame.pts_us), "first frame at {}", frame.pts_us);
    let (frames, pts) = session.read_audio(&mut audio);
    assert!(frames > 0);
    assert!((2_480_000..2_600_000).contains(&pts.unwrap()), "audio at {pts:?}");
    session.close();
}
