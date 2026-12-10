package org.sawiq.collins.domain.media;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;

/**
 * Syntactic gate for operator-supplied media URLs.
 *
 * <p>This runs before a URL is stored or sent anywhere. It rejects everything that is obviously not a public
 * web address: other schemes, embedded credentials, literal loopback/private/link-local addresses and
 * internal host names. It cannot see where a host name resolves to; the client network layer repeats the
 * check against the resolved address before connecting.
 *
 * <p>{@code file:} links are accepted only by the policy of a player's own personal screens. A server never
 * accepts them: the file would exist on one disk only, and letting a server point clients at their own files
 * is exactly what must not happen.
 */
public final class MediaUrlPolicy {

    public static final int MAX_URL_LENGTH = 2048;

    private static final Set<String> INTERNAL_HOST_SUFFIXES = Set.of(".local", ".localhost", ".internal", ".lan", ".home.arpa");

    private final boolean allowPlainHttp;
    private final boolean allowLocalFiles;

    public MediaUrlPolicy(boolean allowPlainHttp) {
        this(allowPlainHttp, false);
    }

    public MediaUrlPolicy(boolean allowPlainHttp, boolean allowLocalFiles) {
        this.allowPlainHttp = allowPlainHttp;
        this.allowLocalFiles = allowLocalFiles;
    }

    /** Result of a URL check; {@link Rejected#reason()} is a stable machine-readable key for localization. */
    public sealed interface Verdict permits Accepted, Rejected {
    }

    /** @param url the trimmed URL that should be stored; {@code host} is empty for a local file */
    public record Accepted(String url, String host) implements Verdict {
    }

    public record Rejected(Reason reason) implements Verdict {
    }

    public enum Reason {
        EMPTY,
        TOO_LONG,
        MALFORMED,
        SCHEME_NOT_ALLOWED,
        CREDENTIALS_NOT_ALLOWED,
        HOST_NOT_PUBLIC
    }

    public Verdict check(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return new Rejected(Reason.EMPTY);
        }
        String url = rawUrl.strip();
        if (url.length() > MAX_URL_LENGTH) {
            return new Rejected(Reason.TOO_LONG);
        }
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            return new Rejected(Reason.MALFORMED);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (scheme.equals("file") && allowLocalFiles) {
            return checkLocalFile(uri, url);
        }
        if (!scheme.equals("https") && !(allowPlainHttp && scheme.equals("http"))) {
            return new Rejected(Reason.SCHEME_NOT_ALLOWED);
        }
        if (uri.getRawUserInfo() != null) {
            return new Rejected(Reason.CREDENTIALS_NOT_ALLOWED);
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            return new Rejected(Reason.MALFORMED);
        }
        host = host.toLowerCase(Locale.ROOT);
        if (!isPublicHostName(host)) {
            return new Rejected(Reason.HOST_NOT_PUBLIC);
        }
        return new Accepted(url, host);
    }

    /** A file on this computer: an absolute path and nothing else, so no network shares ({@code file://host/}). */
    private static Verdict checkLocalFile(URI uri, String url) {
        String authority = uri.getRawAuthority();
        boolean plainPath = uri.getPath() != null && uri.getPath().startsWith("/")
                && (authority == null || authority.isEmpty()) && uri.getRawQuery() == null && uri.getRawFragment() == null;
        return plainPath ? new Accepted(url, "") : new Rejected(Reason.MALFORMED);
    }

    static boolean isPublicHostName(String host) {
        String bare = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        if (bare.equals("localhost") || !bare.contains(".") && !bare.contains(":")) {
            return false;
        }
        for (String suffix : INTERNAL_HOST_SUFFIXES) {
            if (bare.endsWith(suffix)) {
                return false;
            }
        }
        if (IpLiterals.looksLikeIpv4(bare)) {
            return IpLiterals.isPublicIpv4(bare);
        }
        if (bare.contains(":")) {
            return IpLiterals.isPublicIpv6(bare);
        }
        return true;
    }
}
