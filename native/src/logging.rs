//! Minimal stderr logger; the level is set from Java. Minecraft's launcher captures stderr into the game log.

use std::sync::atomic::{AtomicUsize, Ordering};

use log::{Level, LevelFilter, Log, Metadata, Record};

static LEVEL: AtomicUsize = AtomicUsize::new(2);

struct StderrLogger;

impl Log for StderrLogger {
    fn enabled(&self, metadata: &Metadata) -> bool {
        // Dependencies (ureq, rustls) are chatty at debug level; only their warnings and errors pass.
        let ours = metadata.target().starts_with("collins_media");
        let level = metadata.level() as usize;
        level <= LEVEL.load(Ordering::Relaxed) && (ours || level <= Level::Warn as usize)
    }

    fn log(&self, record: &Record) {
        if self.enabled(record.metadata()) {
            let tag = match record.level() {
                Level::Error => "ERROR",
                Level::Warn => "WARN",
                Level::Info => "INFO",
                Level::Debug => "DEBUG",
                Level::Trace => "TRACE",
            };
            eprintln!("[Collins/native] {tag}: {}", record.args());
        }
    }

    fn flush(&self) {}
}

static LOGGER: StderrLogger = StderrLogger;

/// 0 = off, 1 = errors, 2 = warnings, 3 = info, 4 = debug, 5 = trace.
pub fn set_level(level: i32) {
    let level = level.clamp(0, 5) as usize;
    LEVEL.store(level, Ordering::Relaxed);
    let _ = log::set_logger(&LOGGER);
    log::set_max_level(match level {
        0 => LevelFilter::Off,
        1 => LevelFilter::Error,
        2 => LevelFilter::Warn,
        3 => LevelFilter::Info,
        4 => LevelFilter::Debug,
        _ => LevelFilter::Trace,
    });
}
