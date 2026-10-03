package org.sawiq.collins.domain.access;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;

class AccessPolicyTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final ScreenBounds BOUNDS = ScreenBounds.of(new BlockPos(0, 64, 0), new BlockPos(3, 66, 0), Facing.SOUTH);

    private final Screen screen = Screen.create("cinema", OWNER, "minecraft:overworld", BOUNDS, 0);

    private record TestActor(UUID id, Set<Permission> permissions) implements Actor {
        @Override
        public String name() {
            return "tester";
        }

        @Override
        public boolean hasPermission(Permission permission) {
            return permissions.contains(permission);
        }
    }

    @Test
    void lockedScreenOnlyAcceptsOwnerOrBypass() {
        Screen locked = screen.withAccess(AccessLevel.OWNER);
        Actor stranger = new TestActor(UUID.randomUUID(), EnumSet.of(Permission.SCREEN_CONTROL));
        Actor owner = new TestActor(OWNER, EnumSet.of(Permission.SCREEN_CONTROL));
        Actor admin = new TestActor(UUID.randomUUID(), EnumSet.of(Permission.SCREEN_CONTROL, Permission.ADMIN_BYPASS));

        assertFalse(AccessPolicy.canControl(stranger, locked));
        assertTrue(AccessPolicy.canControl(owner, locked));
        assertTrue(AccessPolicy.canControl(admin, locked));
    }

    @Test
    void permissionNodeIsRequiredEvenForOwner() {
        Actor owner = new TestActor(OWNER, EnumSet.noneOf(Permission.class));

        assertFalse(AccessPolicy.canControl(owner, screen));
    }

    @Test
    void broadcastNeedsDedicatedPermission() {
        Actor editor = new TestActor(OWNER, EnumSet.of(Permission.SCREEN_EDIT, Permission.SCREEN_CONTROL));

        assertFalse(AccessPolicy.canSetMode(editor, screen, PlaybackMode.BROADCAST));
        assertFalse(AccessPolicy.canControl(editor, screen.withMode(PlaybackMode.BROADCAST)));
    }
}
