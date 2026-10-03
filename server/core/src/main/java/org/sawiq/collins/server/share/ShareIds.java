package org.sawiq.collins.server.share;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Short, typeable forms of share request ids for commands and the console. */
public final class ShareIds {

    private static final int SHORT_LENGTH = 8;

    private ShareIds() {
    }

    public static String shortId(UUID id) {
        return id.toString().substring(0, SHORT_LENGTH);
    }

    /**
     * Finds the request whose id is {@code typed} or starts with it. Ambiguous or too short prefixes match
     * nothing, so a typo cannot answer the wrong request.
     */
    public static Optional<ShareService.ShareRequest> find(List<ShareService.ShareRequest> pending, String typed) {
        String prefix = typed.strip().toLowerCase(Locale.ROOT);
        if (prefix.length() < 4) {
            return Optional.empty();
        }
        List<ShareService.ShareRequest> matches = pending.stream()
                .filter(request -> request.id().toString().startsWith(prefix))
                .toList();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }
}
