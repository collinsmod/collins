package org.sawiq.collins.forge;

import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import org.sawiq.collins.mc.server.ModServerSide;

/** Server event wiring for Forge 26.x, same as 1.21.6 (EventBus 7: a bus per event). */
final class ForgeServerEvents {

    private ForgeServerEvents() {
    }

    static void register(ModServerSide side, String version) {
        ServerStartedEvent.BUS.addListener(event -> side.onServerStarted(event.getServer(), version));
        ServerStoppingEvent.BUS.addListener(event -> side.onServerStopping());
        TickEvent.ServerTickEvent.Post.BUS.addListener(event -> side.onTick());
        PlayerEvent.PlayerLoggedInEvent.BUS.addListener(event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                side.onJoin(player);
            }
        });
        PlayerEvent.PlayerLoggedOutEvent.BUS.addListener(event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                side.onQuit(player);
            }
        });
        PlayerEvent.PlayerChangedDimensionEvent.BUS.addListener(event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                side.onDimensionChanged(player);
            }
        });
        RegisterCommandsEvent.BUS.addListener(event -> side.registerCommands(event.getDispatcher()));
    }
}
