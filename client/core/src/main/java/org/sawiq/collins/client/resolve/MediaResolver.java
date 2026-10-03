package org.sawiq.collins.client.resolve;

import java.net.URI;
import org.sawiq.collins.client.media.MediaException;

/** Turns a page or file URL into playable tracks. Implementations are stateless and thread-safe. */
public interface MediaResolver {

    /** Short platform id used in diagnostics and caches, for example {@code vk}. */
    String platform();

    boolean canResolve(URI uri);

    ResolvedMedia resolve(URI uri, HttpFetcher http) throws MediaException;
}
