//! `collins-media-bench <url-or-file> [seconds] [--sw] [--start <sec>] [--seek <sec>] [--wait <sec>]`
//!
//! Plays a source headlessly through the same session code the game uses and reports time to first frame,
//! decode throughput, audio buffering and dropped frames. Local paths are allowed here and only here.

use std::sync::Arc;
use std::time::{Duration, Instant};

use collins_media::net::{HttpClient, NetConfig};
use collins_media::session::{Descriptor, STATE_ENDED, STATE_FAILED, STATE_OPENING, Session};

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let Some(source) = args.first() else {
        eprintln!("usage: collins-media-bench <url-or-file> [seconds] [--sw|--hw] [--start <sec>] [--seek <sec>] [--wait <sec>] [--proxy <url>]");
        std::process::exit(2);
    };
    let seconds: f64 = args.get(1).and_then(|s| s.parse().ok()).unwrap_or(10.0);
    let hw_decode = if args.iter().any(|a| a == "--sw") { "never" } else if args.iter().any(|a| a == "--hw") { "always" } else { "auto" };
    let start = flag_value(&args, "--start").and_then(|s| s.parse::<f64>().ok()).unwrap_or(0.0);
    let seek = flag_value(&args, "--seek").and_then(|s| s.parse::<f64>().ok());
    // Seconds to let the buffer fill before the seek, so a seek inside it can be measured.
    let wait = flag_value(&args, "--wait").and_then(|s| s.parse::<f64>().ok()).unwrap_or(0.0);
    let proxy = flag_value(&args, "--proxy").unwrap_or_default();
    let url = if source.starts_with("http://") || source.starts_with("https://") {
        source.clone()
    } else {
        format!("file:{}", std::path::absolute(source).expect("path").display())
    };
    let json = serde_json::json!({
        "video": { "url": url },
        "startUs": (start * 1e6) as i64,
        "hwDecode": hw_decode,
        "audioChannels": 2,
        "allowFiles": true,
        "net": { "proxy": proxy }
    });
    let descriptor = Descriptor::parse(json.to_string().as_bytes()).expect("descriptor");
    let client = Arc::new(HttpClient::new(NetConfig { proxy, ..NetConfig::default() }).expect("client"));
    collins_media::set_log_level(std::env::var("COLLINS_LOG").ok().and_then(|v| v.parse().ok()).unwrap_or(2));
    collins_media::media::init();
    println!("libav {}", collins_media::media::libav_version());

    let started = Instant::now();
    let session = Session::start(descriptor, client);
    while session.state() == STATE_OPENING && started.elapsed() < Duration::from_secs(30) {
        std::thread::sleep(Duration::from_millis(2));
    }
    if session.state() == STATE_FAILED {
        println!("failed: {}", session.error());
        std::process::exit(1);
    }
    let first_frame = started.elapsed();
    let info = session.info();
    println!("ready after {:.0} ms: {}x{} {:.2} fps, duration {:.1} s, video {}, audio {}, hw {}",
             first_frame.as_secs_f64() * 1000.0, info.width, info.height, info.frame_rate, info.duration_us as f64 / 1e6,
             info.has_video, info.has_audio, info.hardware);

    if let Some(target) = seek {
        std::thread::sleep(Duration::from_secs_f64(wait));
        let before = Instant::now();
        session.seek((target * 1e6) as i64);
        let mut out = [0i16; 2];
        loop {
            if session.acquire_frame((target * 1e6) as i64).is_some() || before.elapsed() > Duration::from_secs(20) {
                break;
            }
            session.read_audio(&mut out);
            std::thread::sleep(Duration::from_millis(1));
        }
        println!("seek to {target:.1} s showed a frame after {:.0} ms", before.elapsed().as_secs_f64() * 1000.0);
    }

    // Consume as fast as the decoder allows to measure throughput, draining audio alongside.
    let mut audio = vec![0i16; 4096 * 2];
    let mut audio_frames = 0usize;
    let mut shown = 0u64;
    let run = Instant::now();
    while run.elapsed().as_secs_f64() < seconds {
        if session.acquire_frame(i64::MAX).is_some() {
            shown += 1;
        }
        audio_frames += session.read_audio(&mut audio).0;
        match session.state() {
            STATE_ENDED => break,
            STATE_FAILED => {
                println!("failed: {}", session.error());
                break;
            }
            _ => std::thread::sleep(Duration::from_micros(200)),
        }
    }
    let elapsed = run.elapsed().as_secs_f64();
    let stats = session.stats();
    println!("decoded {} frames in {:.1} s ({:.0} fps), shown {}, dropped {}, audio {:.1} s",
             stats.frames_decoded, elapsed, stats.frames_decoded as f64 / elapsed, shown, stats.frames_dropped,
             audio_frames as f64 / 48_000.0);
    session.close();
    std::thread::sleep(Duration::from_millis(100));
}

fn flag_value(args: &[String], flag: &str) -> Option<String> {
    args.iter().position(|a| a == flag).and_then(|i| args.get(i + 1)).cloned()
}
