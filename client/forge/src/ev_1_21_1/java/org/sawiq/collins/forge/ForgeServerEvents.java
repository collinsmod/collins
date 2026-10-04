package org.sawiq.collins.forge;

import java.util.function.Consumer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import org.sawiq.collins.mc.server.ModServerSide;

/** Server event wiring for Forge 1.21.1 - 1.21.5 (one shared bus). */
final class ForgeServerEvents {

    private ForgeServerEvents() {
    }

    static void register(ModServerSide side, String version) {
        on(ServerStartedEvent.class, event -> side.onServerStarted(event.getServer(), version));
        on(ServerStoppingEvent.class, event -> side.onServerStopping());
        on(TickEvent.ServerTickEvent.Post.class, event -> side.onTick());
        on(PlayerEvent.PlayerLoggedInEvent.class, event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                side.onJoin(player);
            }
        });
        on(PlayerEvent.PlayerLoggedOutEvent.class, event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                side.onQuit(player);
            }
        });
        on(PlayerEvent.PlayerChangedDimensionEvent.class, event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                side.onDimensionChanged(player);
            }
        });
        on(RegisterCommandsEvent.class, event -> side.registerCommands(event.getDispatcher()));
    }

    private static <T extends Event> void on(Class<T> type, Consumer<T> listener) {
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, type, listener);
    }
}
