package org.sawiq.collins.neoforge;

/** NeoForge calls that differ between versions; newer NeoForge announces optional channels by itself. */
final class NeoForgeCompat {

    private NeoForgeCompat() {
    }

    /** Called after joining a server. */
    static void announceChannel() {
    }
}
