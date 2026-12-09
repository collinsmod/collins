//! Compiles the C layer over libav and links FFmpeg.
//!
//! FFmpeg is taken from `FFMPEG_DIR` (with `include/` and `lib/`). Without it, the pinned development build
//! unpacked into `.deps/ffmpeg-<platform>` is used. `COLLINS_FFMPEG_STATIC=1` links static libraries, which is
//! what release builds do; development builds link the shared ones.

use std::env;
use std::path::PathBuf;

fn main() {
    let manifest = PathBuf::from(env::var("CARGO_MANIFEST_DIR").unwrap());
    let ffmpeg = env::var_os("FFMPEG_DIR").map(PathBuf::from).unwrap_or_else(|| {
        let platform = match env::var("CARGO_CFG_TARGET_OS").unwrap().as_str() {
            "windows" => "ffmpeg-win64",
            "macos" => "ffmpeg-macos",
            _ => "ffmpeg-linux64",
        };
        manifest.join(".deps").join(platform)
    });
    let include = ffmpeg.join("include");
    let lib = ffmpeg.join("lib");
    if !include.join("libavformat").exists() {
        panic!("FFmpeg headers not found in {}. Set FFMPEG_DIR or unpack the dev build into native/.deps.", include.display());
    }

    cc::Build::new()
        .file("csrc/cav.c")
        .include("csrc")
        .include(&include)
        .warnings(true)
        .compile("cav");

    println!("cargo:rerun-if-changed=csrc/cav.c");
    println!("cargo:rerun-if-changed=csrc/cav.h");
    println!("cargo:rerun-if-env-changed=FFMPEG_DIR");
    println!("cargo:rerun-if-env-changed=COLLINS_FFMPEG_STATIC");
    println!("cargo:rustc-link-search=native={}", lib.display());
    let is_static = env::var("COLLINS_FFMPEG_STATIC").as_deref() == Ok("1");
    let kind = if is_static { "static" } else { "dylib" };
    for name in ["avformat", "avcodec", "swresample", "swscale", "avutil"] {
        println!("cargo:rustc-link-lib={kind}={name}");
    }
    if is_static {
        // What the static libraries themselves pull in from the system (see native/ffmpeg-build/build.sh).
        match env::var("CARGO_CFG_TARGET_OS").unwrap().as_str() {
            "windows" => {
                for name in ["bcrypt", "ole32", "user32"] {
                    println!("cargo:rustc-link-lib=dylib={name}");
                }
            }
            "macos" => {
                for framework in ["CoreFoundation", "CoreMedia", "CoreVideo", "CoreServices", "VideoToolbox"] {
                    println!("cargo:rustc-link-lib=framework={framework}");
                }
            }
            _ => {
                for name in ["m", "pthread"] {
                    println!("cargo:rustc-link-lib=dylib={name}");
                }
            }
        }
    }
}
