//! Collins native media engine.
//!
//! The JVM talks to this library through a handful of JNI functions that take and return only numbers and raw
//! memory addresses. Java owns every buffer it passes in (allocated with LWJGL's `MemoryUtil`), so no JNI
//! object handling is needed and the ABI is identical on every JDK.

pub mod jni;
mod logging;
pub mod media;
pub mod net;
pub mod session;

/// 0 = off … 5 = trace; native logs go to stderr.
pub fn set_log_level(level: i32) {
    logging::set_level(level);
}

/// Bumped on any change to the JNI functions or the memory layouts they write.
pub const ABI_VERSION: i32 = 1;
