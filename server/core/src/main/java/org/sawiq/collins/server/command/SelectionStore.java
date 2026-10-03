package org.sawiq.collins.server.command;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.ScreenBounds;

/** Two corners per player, picked before creating a screen. Bounded by the number of online players. */
public final class SelectionStore {

    /** A player's corners; either may still be missing. */
    public record Selection(String dimension, BlockPos first, BlockPos second) {

        public Optional<ScreenBounds> toBounds(double viewerX, double viewerY, double viewerZ) {
            if (first == null || second == null) {
                return Optional.empty();
            }
            BlockPos min = BlockPos.min(first, second);
            BlockPos max = BlockPos.max(first, second);
            Facing facing;
            if (min.z() == max.z()) {
                facing = viewerZ > min.z() + 0.5 ? Facing.SOUTH : Facing.NORTH;
            } else if (min.x() == max.x()) {
                facing = viewerX > min.x() + 0.5 ? Facing.EAST : Facing.WEST;
            } else if (min.y() == max.y()) {
                facing = viewerY > min.y() + 0.5 ? Facing.UP : Facing.DOWN;
            } else {
                return Optional.empty();
            }
            return Optional.of(ScreenBounds.of(min, max, facing));
        }
    }

    private final Map<UUID, Selection> selections = new ConcurrentHashMap<>();

    public Selection setCorner(UUID player, String dimension, int corner, BlockPos pos) {
        return selections.compute(player, (id, old) -> {
            Selection base = old == null || !old.dimension().equals(dimension) ? new Selection(dimension, null, null) : old;
            return corner == 1 ? new Selection(dimension, pos, base.second()) : new Selection(dimension, base.first(), pos);
        });
    }

    public Optional<Selection> get(UUID player) {
        return Optional.ofNullable(selections.get(player));
    }

    public void clear(UUID player) {
        selections.remove(player);
    }
}
