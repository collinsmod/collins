package org.sawiq.collins.protocol.model;

import java.util.EnumSet;
import java.util.Set;

/** Server-side abilities granted to one player, sent in the welcome. Bit positions are append-only. */
public enum ServerFeature {
    CREATE_SCREENS(0),
    ADMIN_MENU(1),
    PLAIN_HTTP_MEDIA(2),
    APPROVE_SHARES(3),
    REQUEST_SHARES(4);

    private final int bit;

    ServerFeature(int bit) {
        this.bit = bit;
    }

    public static long toMask(Set<ServerFeature> features) {
        long mask = 0;
        for (ServerFeature feature : features) {
            mask |= 1L << feature.bit;
        }
        return mask;
    }

    public static Set<ServerFeature> fromMask(long mask) {
        Set<ServerFeature> features = EnumSet.noneOf(ServerFeature.class);
        for (ServerFeature feature : values()) {
            if ((mask & (1L << feature.bit)) != 0) {
                features.add(feature);
            }
        }
        return features;
    }
}
