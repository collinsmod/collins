#!/usr/bin/env bash
# Builds the trimmed static FFmpeg that collins_media links (plan section 9.3).
#
#   native/ffmpeg-build/build.sh <install-prefix> [extra configure flags...]
#
# LGPL only (no --enable-gpl), no programs, no network or file protocols: every byte reaches libav through
# Collins' own I/O. Run from MSYS2 MinGW64 on Windows, natively on Linux and macOS. Cross builds pass
# --enable-cross-compile --arch=... --target-os=... --cross-prefix=... as extra flags.
set -euo pipefail

FFMPEG_VERSION="${FFMPEG_VERSION:-7.1.1}"
PREFIX="$(mkdir -p "$1" && cd "$1" && pwd)"
shift
WORK="${FFMPEG_WORK:-$(pwd)/.ffmpeg-work}"
mkdir -p "$WORK"
cd "$WORK"

if [ ! -d "ffmpeg-$FFMPEG_VERSION" ]; then
    curl -fsSL "https://ffmpeg.org/releases/ffmpeg-$FFMPEG_VERSION.tar.xz" -o ffmpeg.tar.xz
    tar -xf ffmpeg.tar.xz
fi
cd "ffmpeg-$FFMPEG_VERSION"

case "$(uname -s)" in
    MINGW*|MSYS*) hw=(--enable-d3d11va --enable-dxva2
        --enable-hwaccel=h264_d3d11va,hevc_d3d11va,vp9_d3d11va,av1_d3d11va,h264_dxva2,hevc_dxva2,vp9_dxva2) ;;
    Darwin) hw=(--enable-videotoolbox --enable-hwaccel=h264_videotoolbox,hevc_videotoolbox,vp9_videotoolbox,av1_videotoolbox) ;;
    # VA-API would make libva a hard runtime dependency of every Linux client; software decoding there.
    *) hw=() ;;
esac

./configure \
    --prefix="$PREFIX" \
    --disable-everything --disable-programs --disable-doc --disable-network --disable-autodetect \
    --disable-avdevice --disable-avfilter --disable-postproc \
    --enable-static --disable-shared --enable-pic \
    --enable-avcodec --enable-avformat --enable-swresample --enable-swscale \
    --enable-decoder=h264,hevc,vp8,vp9,av1,aac,aac_latm,opus,mp3,mp3float,vorbis,flac \
    --enable-demuxer=mov,matroska,hls,mpegts,flv,aac,mp3,ogg,webm_dash_manifest \
    --enable-parser=h264,hevc,vp8,vp9,av1,aac,aac_latm,opus,mpegaudio,vorbis,flac \
    --enable-bsf=h264_mp4toannexb,hevc_mp4toannexb,aac_adtstoasc,vp9_superframe_split \
    --enable-hwaccel=h264_d3d11va,hevc_d3d11va,vp9_d3d11va,av1_d3d11va,h264_dxva2,hevc_dxva2,vp9_dxva2 \
    --enable-hwaccel=h264_videotoolbox,hevc_videotoolbox,vp9_videotoolbox,av1_videotoolbox \
    "${hw[@]}" \
    "$@"
make -j"$(getconf _NPROCESSORS_ONLN 2>/dev/null || sysctl -n hw.ncpu)"
make install

# Licences travel with the binaries (plan section 9.3: LGPL source reference inside the jar).
mkdir -p "$PREFIX/licenses"
cp COPYING.LGPLv2.1 "$PREFIX/licenses/FFmpeg-LGPL-2.1.txt"
echo "FFmpeg $FFMPEG_VERSION, https://ffmpeg.org/releases/ffmpeg-$FFMPEG_VERSION.tar.xz" > "$PREFIX/licenses/FFmpeg-SOURCE.txt"
