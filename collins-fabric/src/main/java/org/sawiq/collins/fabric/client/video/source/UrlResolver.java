package org.sawiq.collins.fabric.client.video.source;

import org.sawiq.collins.fabric.client.video.screen.VideoPlayer;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * URL resolution and HTTP probing utilities.
 * Extracted from {@link VideoPlayer} to separate network probing logic
 * from the playback lifecycle.
 */
public final class UrlResolver {

    private UrlResolver() {
    }

    private static final boolean DEBUG = VideoPlayer.DEBUG;

    static void dbg(String msg) {
        if (!DEBUG) return;
        try {
            System.out.println("[CollinsVideo] " + msg);
        } catch (Exception ignored) {
        }
    }

    // ==================== URL utilities ====================

    /**
     * Strips the fragment portion (everything after {@code #}) from a URL.
     */
    public static String stripFragment(String url) {
        if (url == null) return null;
        int i = url.indexOf('#');
        if (i < 0) return url;
        return url.substring(0, i);
    }

    /**
     * Checks whether the given URL is a Dropbox direct-download link.
     */
    public static boolean isDropboxDownloadUrl(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase(Locale.ROOT);
        if (!(u.startsWith("http://") || u.startsWith("https://"))) return false;
        if (u.contains("dropboxusercontent.com")) return true;
        if (u.contains("dropbox.com") && (u.contains("dl=1") || u.contains("raw=1"))) return true;
        return false;
    }

    /**
     * Heuristic: looks like a static/direct video URL by extension. Used
     * together with the probed Content-Type so we cache .mp4-style links
     * even when the upstream server reports {@code application/octet-stream}
     * or omits the header entirely.
     */
    public static boolean looksLikeDirectVideoUrl(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(Locale.ROOT);
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        return u.endsWith(".mp4") || u.endsWith(".webm") || u.endsWith(".mkv")
                || u.endsWith(".mov") || u.endsWith(".m4v") || u.endsWith(".ts");
    }

    // ==================== HTTP helpers ====================

    /**
     * Reads up to {@code maxBytes} bytes from the input stream as UTF-8.
     */
    public static String readLimitedUtf8(InputStream in, int maxBytes) throws Exception {
        if (in == null) return null;
        int limit = Math.max(1, maxBytes);
        ByteArrayOutputStream bout = new ByteArrayOutputStream(Math.min(16_384, limit));
        byte[] buf = new byte[8_192];
        int r;
        while (bout.size() < limit) {
            int need = Math.min(buf.length, limit - bout.size());
            r = in.read(buf, 0, need);
            if (r < 0) break;
            if (r == 0) break;
            bout.write(buf, 0, r);
        }
        return new String(bout.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * Extracts a likely media URL from an HTML page by scanning for
     * http(s) links pointing to known video extensions or Dropbox.
     */
    public static String extractLikelyMediaUrl(String html) {
        if (html == null || html.isBlank()) return null;

        String h = html;
        int i = 0;
        String best = null;
        while (true) {
            int p = h.indexOf("http", i);
            if (p < 0) break;

            int end = p;
            while (end < h.length()) {
                char ch = h.charAt(end);
                if (ch == '"' || ch == '\'' || ch == '<' || Character.isWhitespace(ch)) break;
                end++;
            }

            if (end > p) {
                String cand = h.substring(p, end);
                cand = cand.replace("&amp;", "&");
                while (!cand.isEmpty()) {
                    char last = cand.charAt(cand.length() - 1);
                    if (last == ')' || last == ']' || last == '}' || last == '.' || last == ',' || last == ';') {
                        cand = cand.substring(0, cand.length() - 1);
                        continue;
                    }
                    break;
                }
                if (cand.length() <= 2048) {
                    String lc = cand.toLowerCase(Locale.ROOT);
                    if (lc.contains(".mp4") || lc.contains(".webm") || lc.contains(".mkv") || lc.contains(".mov")) {
                        return cand;
                    }
                    if (lc.contains("dropbox.com") && (lc.contains("dl=1") || lc.contains("raw=1"))) {
                        best = cand;
                    }
                }
            }

            i = Math.max(end, p + 4);
        }

        return best;
    }

    // ==================== URL resolution ====================

    /**
     * Follows HTTP redirects (up to 5 hops) to resolve the final URL.
     * Returns the resolved URL if it differs from the input, or {@code null}
     * if no redirect occurred or resolution failed.
     */
    public static String tryResolveUrl(String url) {
        if (url == null) return null;
        String u = url.trim();
        if (!(u.startsWith("http://") || u.startsWith("https://"))) return null;

        try {
            String cur = u;
            for (int i = 0; i < 5; i++) {
                URL base = new URL(cur);
                HttpURLConnection c = (HttpURLConnection) base.openConnection();
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod("GET");
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0");
                c.setRequestProperty("Accept", "*/*");
                c.setRequestProperty("Accept-Encoding", "identity");

                int code = c.getResponseCode();

                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || loc.isBlank()) {
                        c.disconnect();
                        break;
                    }
                    URL next = new URL(base, loc);
                    c.disconnect();
                    cur = next.toString();
                    continue;
                }

                if (code == 401 || code == 403) {
                    c.disconnect();
                    return null;
                }

                c.disconnect();
                return cur.equals(u) ? null : cur;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    // ==================== HTTP probing ====================

    /**
     * Result of probing a URL with an HTTP Range request.
     */
    public static final class ProbeResult {
        public final String finalUrl;
        public final String contentType;
        public final boolean supportsRange;
        public final boolean isHttp;
        public final String contentDisposition;
        public final int httpCode;
        public final long contentLength;

        public ProbeResult(String finalUrl, String contentType, boolean supportsRange, boolean isHttp, String contentDisposition, int httpCode, long contentLength) {
            this.finalUrl = finalUrl;
            this.contentType = contentType;
            this.supportsRange = supportsRange;
            this.isHttp = isHttp;
            this.contentDisposition = contentDisposition;
            this.httpCode = httpCode;
            this.contentLength = contentLength;
        }
    }

    /**
     * Probes a URL with an HTTP Range request to determine content type,
     * range support, content length, and final URL after redirects.
     */
    public static ProbeResult probeUrl(String url) {
        if (url == null) return null;
        String u = stripFragment(url.trim());
        boolean isHttp = (u.startsWith("http://") || u.startsWith("https://"));
        if (!isHttp) return null;

        try {
            String cur = u;
            for (int i = 0; i < 5; i++) {
                URL base = new URL(cur);
                HttpURLConnection c = (HttpURLConnection) base.openConnection();
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod("GET");
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0");
                c.setRequestProperty("Accept", "*/*");
                c.setRequestProperty("Range", "bytes=0-1");
                c.setRequestProperty("Accept-Encoding", "identity");

                int code = c.getResponseCode();
                dbg("probe: GET " + cur + " -> " + code);

                if (code == 401 || code == 403 || code == 416) {
                    try { c.disconnect(); } catch (Exception ignored) {}
                    c = (HttpURLConnection) base.openConnection();
                    c.setInstanceFollowRedirects(false);
                    c.setRequestMethod("GET");
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(8000);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0");
                    c.setRequestProperty("Accept", "*/*");
                    c.setRequestProperty("Accept-Encoding", "identity");
                    code = c.getResponseCode();
                    dbg("probe: retry GET(no-range) " + cur + " -> " + code);
                }

                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null || loc.isBlank()) return new ProbeResult(cur, null, false, true, null, code, -1L);
                    URL next = new URL(base, loc);
                    cur = next.toString();
                    continue;
                }

                if (code < 200 || code >= 400) {
                    String ct = null;
                    try {
                        ct = c.getHeaderField("Content-Type");
                    } catch (Exception ignored) {
                    }
                    dbg("probe: http error code=" + code + " url=" + cur + " ct=" + ct);
                    c.disconnect();
                    return new ProbeResult(cur, ct, false, true, null, code, -1L);
                }

                String ct = c.getHeaderField("Content-Type");
                String ar = c.getHeaderField("Accept-Ranges");
                boolean supportsRange = false;
                if (code == 206) supportsRange = true;
                if (ar != null && ar.toLowerCase(Locale.ROOT).contains("bytes")) supportsRange = true;
                String cd = c.getHeaderField("Content-Disposition");
                long len = -1L;
                try {
                    len = c.getContentLengthLong();
                } catch (Exception ignored) {
                }
                // Content-Length on a Range request reports the size of
                // the requested slice, not the whole resource. Parse the
                // total from Content-Range when present so the caller can
                // correctly decide whether to stream or cache to disk.
                if (code == 206) {
                    String contentRange = c.getHeaderField("Content-Range");
                    if (contentRange != null) {
                        int slash = contentRange.indexOf('/');
                        if (slash >= 0 && slash + 1 < contentRange.length()) {
                            String total = contentRange.substring(slash + 1).trim();
                            if (!total.isEmpty() && !"*".equals(total)) {
                                try {
                                    len = Long.parseLong(total);
                                } catch (NumberFormatException ignored) {
                                }
                            }
                        }
                    }
                }
                dbg("probe: finalUrl=" + cur + " ct=" + ct + " ar=" + ar + " len=" + len + " supportsRange=" + supportsRange + " cd=" + cd);
                c.disconnect();
                return new ProbeResult(cur, ct, supportsRange, true, cd, code, len);
            }
        } catch (Exception e) {
            dbg("probe: exception " + e + " url=" + u);
        }

        return null;
    }
}
