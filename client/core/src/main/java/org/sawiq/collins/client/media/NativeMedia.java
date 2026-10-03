package org.sawiq.collins.client.media;

/**
 * JNI functions of the {@code collins_media} library. Arguments are numbers and raw addresses of memory owned
 * by the caller; layouts are documented in {@code native/src/jni.rs}. Use {@link MediaSession} instead of
 * calling these directly.
 */
final class NativeMedia {

    /** Must match {@code ABI_VERSION} in {@code native/src/lib.rs}. */
    static final int ABI_VERSION = 1;

    static final int FRAME_INFO_BYTES = 72;
    static final int MEDIA_INFO_BYTES = 40;
    static final int STATS_BYTES = 32;

    private NativeMedia() {
    }

    static native int abiVersion();

    static native void setLogLevel(int level);

    static native int libavVersion(long dst, int capacity);

    static native long open(long json, int jsonLength, long err, int errCapacity);

    static native int state(long handle);

    static native int info(long handle, long out);

    static native int acquireFrame(long handle, long targetUs, long out);

    static native int readAudio(long handle, long dst, int maxFrames, long ptsOut);

    static native int seek(long handle, long targetUs);

    static native int stats(long handle, long out);

    static native int error(long handle, long dst, int capacity);

    static native void kill(long handle);

    static native void close(long handle);

    static native long httpFetch(long json, int jsonLength, long err, int errCapacity);

    static native int httpStatus(long handle);

    static native int httpBodyLength(long handle);

    static native int httpBodyCopy(long handle, long dst, int capacity);

    static native int httpFinalUrl(long handle, long dst, int capacity);

    static native int httpContentType(long handle, long dst, int capacity);

    static native void httpFree(long handle);
}
