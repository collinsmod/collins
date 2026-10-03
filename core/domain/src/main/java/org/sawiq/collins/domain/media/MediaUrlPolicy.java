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
 */
public final class MediaUrlPolicy {

    public static final int MAX_URL_LENGTH = 2048;

    private static final Set<String> INTERNAL_HOST_SUFFIXES = Set.of(".local", ".localhost", ".internal", ".lan", ".home.arpa");

    private final boolean allowPlainHttp;

    public MediaUrlPolicy(boolean allowPlainHttp) {
        this.allowPlainHttp = allowPlainHttp;
    }

    /** Result of a URL check; {@link Rejected#reason()} is a stable machine-readable key for localization. */
    public sealed interface Verdict permits Accepted, Rejected {
    }

    /** @param url the trimmed URL that should be stored */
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
