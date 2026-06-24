package org.sawiq.collins.fabric.client.video.decode;

import org.sawiq.collins.fabric.client.video.source.VideoCache;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * An {@link InputStream} that downloads from an HTTP source while simultaneously
 * writing the bytes to a local file. Bytes are teed: every byte read from the
 * network is written to the file <em>and</em> returned to the caller (FFmpeg).
 *
 * <p>This enables <b>progressive playback</b> for servers that do not support
 * HTTP Range requests: instead of waiting for the full download to complete
 * before starting playback, FFmpeg begins decoding as soon as the first bytes
 * arrive. When FFmpeg reads faster than the network can deliver, {@code read()}
 * blocks until more data is available — natural backpressure.
 *
 * <p>The sidecar file becomes a complete cache entry once the download finishes.
 * If playback is stopped mid-download, the partial file remains on disk and can
 * be resumed (re-downloaded from scratch — HTTP doesn't let us resume from a
 * byte offset without Range support, which is precisely the scenario this
 * class targets).
 *
 * <h2>Thread safety</h2>
 * The HTTP read loop runs on the calling thread (FFmpeg's grab loop). There is
 * no separate download thread — the download rate is inherently paced by
 * FFmpeg's consumption rate, which is exactly the desired backpressure.
 *
 * <h2>Limitations</h2>
 * <ul>
 *   <li>Non-seekable: FFmpeg receives a pipe stream, so seeking within the
 *       video is not possible during progressive playback. This is acceptable
 *       because the target scenario (no Range support) precludes HTTP-based
 *       seeking anyway.</li>
 *   <li>MP4 files with {@code moov} at the end: FFmpeg must scan the entire
 *       stream to find metadata. Playback will not start until the moov atom
 *       is reached. For WebM/MKV/TS this is not an issue — their containers
 *       are designed for streaming.</li>
 * </ul>
 */
public final class ProgressiveDownloadStream extends InputStream {

    private final InputStream httpIn;
    private final OutputStream fileOut;
    private final Path filePath;
    private long totalRead = 0L;
    private boolean closed = false;
    private boolean downloadComplete = false;

    /**
     * @param httpIn   the raw HTTP response body
     * @param fileOut  the output stream writing to the cache file
     * @param filePath the cache file path (for logging / completion checks)
     */
    public ProgressiveDownloadStream(InputStream httpIn, OutputStream fileOut, Path filePath) {
        this.httpIn = httpIn;
        this.fileOut = fileOut;
        this.filePath = filePath;
    }

    @Override
    public int read() throws IOException {
        if (closed) return -1;
        int b = httpIn.read();
        if (b >= 0) {
            fileOut.write(b);
            totalRead++;
        } else {
            finishDownload();
        }
        return b;
    }

    @Override
    public int read(byte[] buf, int off, int len) throws IOException {
        if (closed) return -1;
        if (downloadComplete) return -1;
        int n = httpIn.read(buf, off, len);
        if (n > 0) {
            fileOut.write(buf, off, n);
            totalRead += n;
        } else if (n < 0) {
            finishDownload();
        }
        return n;
    }

    private void finishDownload() throws IOException {
        if (downloadComplete) return;
        downloadComplete = true;
        try {
            fileOut.flush();
        } catch (IOException ignored) {
        }
        VideoCache.dbg("ProgressiveDownloadStream: download complete, total=" + totalRead + " path=" + filePath);
    }

    /** Total bytes read so far (for progress reporting). */
    public long getTotalRead() {
        return totalRead;
    }

    /** True when the HTTP source has been fully consumed. */
    public boolean isDownloadComplete() {
        return downloadComplete;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        try {
            if (!downloadComplete) {
                finishDownload();
            }
        } catch (IOException ignored) {
        }
        try {
            fileOut.close();
        } catch (IOException ignored) {
        }
        try {
            httpIn.close();
        } catch (IOException ignored) {
        }
    }

    /**
     * Ensures the cache file is flushed and closed without marking the stream
     * as closed. Used when FFmpeg finishes playback before the download
     * completes (e.g., user stops the video) — the file remains on disk
     * as a partial cache entry.
     */
    public void abandonDownload() {
        if (closed) return;
        closed = true;
        try { fileOut.flush(); } catch (IOException ignored) {}
        try { fileOut.close(); } catch (IOException ignored) {}
        try { httpIn.close(); } catch (IOException ignored) {}
        VideoCache.dbg("ProgressiveDownloadStream: abandoned at " + totalRead + " bytes, path=" + filePath);
    }
}
