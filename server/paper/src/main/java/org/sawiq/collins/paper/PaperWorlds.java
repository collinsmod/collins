package org.sawiq.collins.paper;

import org.bukkit.World;

/** Maps Bukkit worlds to the dimension keys clients see, for example {@code minecraft:overworld}. */
final class PaperWorlds {

    private PaperWorlds() {
    }

    static String dimensionOf(World world) {
        return world.getKey().toString();
    }
}
