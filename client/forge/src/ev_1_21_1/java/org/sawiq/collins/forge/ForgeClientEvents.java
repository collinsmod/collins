package org.sawiq.collins.forge;

import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.SystemMessageReceivedEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.local.LocalCommands;

/** Client event wiring for Forge 1.21.1 - 1.21.5 (one shared bus, cancelling through setCanceled). */
final class ForgeClientEvents {

    private ForgeClientEvents() {
    }

    static void register(CollinsClient client) {
        on(ClientPlayerNetworkEvent.LoggingIn.class, event -> client.onJoin());
        on(ClientPlayerNetworkEvent.LoggingOut.class, event -> client.onDisconnect());
        on(TickEvent.ClientTickEvent.Pre.class, event -> client.beforeTick());
        on(TickEvent.ClientTickEvent.Post.class, event -> client.tick());
        on(RegisterClientCommandsEvent.class, event -> event.getDispatcher().register(
                new LocalCommands<CommandSourceStack>(client, CommandSourceStack::sendSystemMessage).build()));
        on(ClientChatReceivedEvent.Player.class, event -> {
            if (!client.allowChatMessage(event.getBoundChatType().name().getString(), event.getMessage().getString())) {
                event.setCanceled(true);
            }
        });
        on(SystemMessageReceivedEvent.class, event -> {
            if (!event.isOverlay() && !client.allowChatMessage(null, event.getMessage().getString())) {
                event.setCanceled(true);
            }
        });
    }

    private static <T extends Event> void on(Class<T> type, Consumer<T> listener) {
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, type, listener);
    }

    static void registerKeys(FMLJavaModLoadingContext context, List<KeyMapping> keys) {
        context.getModEventBus().addListener((RegisterKeyMappingsEvent event) -> keys.forEach(event::register));
    }
}
