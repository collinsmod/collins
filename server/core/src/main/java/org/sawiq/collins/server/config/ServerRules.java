package org.sawiq.collins.server.config;

import java.util.List;
import java.util.Locale;
import org.sawiq.collins.domain.media.MediaUrlPolicy;
import org.sawiq.collins.domain.screen.ScreenBounds;

/**
 * Operator-tunable limits the server enforces.
 *
 * @param allowPlainHttp         accept {@code http://} media in addition to {@code https://}
 * @param domainAllowlist        when non-empty, media hosts must match one of these domains (or a subdomain)
 * @param maxScreenSideBlocks    largest allowed width or height of a screen
 * @param maxScreensPerPlayer    screens one player may own; admins with bypass are exempt
 * @param maxVideoHeight         server-wide quality cap sent to clients, {@code 0} for none
 * @param editorReachBlocks      how far a player may stand from a screen to open its editor
 * @param actionsPerTenSeconds   per-player rate limit for editor actions
 * @param allowLocalFiles        accept {@code file:} links; only for a player's personal screens, never read from a
 *                               server config
 */
public record ServerRules(
        boolean allowPlainHttp,
        List<String> domainAllowlist,
        int maxScreenSideBlocks,
        int maxScreensPerPlayer,
        int maxVideoHeight,
        int editorReachBlocks,
        int actionsPerTenSeconds,
        boolean allowLocalFiles) {

    public static final ServerRules DEFAULTS = new ServerRules(false, List.of(), 32, 8, 0, 48, 30);

    public ServerRules(boolean allowPlainHttp, List<String> domainAllowlist, int maxScreenSideBlocks,
                       int maxScreensPerPlayer, int maxVideoHeight, int editorReachBlocks, int actionsPerTenSeconds) {
        this(allowPlainHttp, domainAllowlist, maxScreenSideBlocks, maxScreensPerPlayer, maxVideoHeight, editorReachBlocks,
                actionsPerTenSeconds, false);
    }

    public ServerRules {
        domainAllowlist = domainAllowlist.stream()
                .map(domain -> domain.strip().toLowerCase(Locale.ROOT))
                .filter(domain -> !domain.isEmpty())
                .toList();
        maxScreenSideBlocks = Math.clamp(maxScreenSideBlocks, 1, ScreenBounds.MAX_SIDE_BLOCKS);
        maxScreensPerPlayer = Math.max(0, maxScreensPerPlayer);
        maxVideoHeight = Math.max(0, maxVideoHeight);
        editorReachBlocks = Math.clamp(editorReachBlocks, 4, 256);
        actionsPerTenSeconds = Math.clamp(actionsPerTenSeconds, 1, 1000);
    }

    public MediaUrlPolicy urlPolicy() {
        return new MediaUrlPolicy(allowPlainHttp, allowLocalFiles);
    }

    public boolean isHostAllowed(String host) {
        if (domainAllowlist.isEmpty()) {
            return true;
        }
        for (String domain : domainAllowlist) {
            if (host.equals(domain) || host.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }
}
