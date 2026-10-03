package org.sawiq.collins.domain.media;

import java.util.Objects;

/**
 * Media chosen for a screen: the URL an operator entered plus an optional display title.
 *
 * <p>The URL is stored exactly as accepted by {@link MediaUrlPolicy}; resolving it into playable tracks is
 * the client's job.
 */
public record MediaRef(String url, String title) {

    public static final int MAX_TITLE_LENGTH = 200;
    public static final MediaRef NONE = new MediaRef("", "");

    public MediaRef {
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(title, "title");
        if (url.length() > MediaUrlPolicy.MAX_URL_LENGTH) {
            throw new IllegalArgumentException("URL longer than " + MediaUrlPolicy.MAX_URL_LENGTH);
        }
        if (title.length() > MAX_TITLE_LENGTH) {
            title = title.substring(0, MAX_TITLE_LENGTH);
        }
    }

    public static MediaRef of(String url) {
        return new MediaRef(url, "");
    }

    public boolean isPresent() {
        return !url.isEmpty();
    }
}
