package org.sawiq.collins.forge;

import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.SystemMessageReceivedEvent;
import net.minecraftforge.event.TickEvent;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.local.LocalCommands;

/** Client event wiring for Forge 1.21.6 and newer (EventBus 7: a bus per event, cancelling by returning true). */
final class ForgeClientEvents {

    private ForgeClientEvents() {
    }

    static void register(CollinsClient client) {
        ClientPlayerNetworkEvent.LoggingIn.BUS.addListener(event -> client.onJoin());
        ClientPlayerNetworkEvent.LoggingOut.BUS.addListener(event -> client.onDisconnect());
        TickEvent.ClientTickEvent.Pre.BUS.addListener(event -> client.beforeTick());
        TickEvent.ClientTickEvent.Post.BUS.addListener(event -> client.tick());
        RegisterClientCommandsEvent.BUS.addListener(event -> event.getDispatcher().register(
                new LocalCommands<CommandSourceStack>(client, CommandSourceStack::sendSystemMessage).build()));
        ClientChatReceivedEvent.Player.BUS.addListener(event -> !client.allowChatMessage(
                event.getBoundChatType().name().getString(), event.getMessage().getString()));
        SystemMessageReceivedEvent.BUS.addListener(event ->
                !event.isOverlay() && !client.allowChatMessage(null, event.getMessage().getString()));
    }

    static void registerKeys(FMLJavaModLoadingContext context, List<KeyMapping> keys) {
        RegisterKeyMappingsEvent.getBus(context.getModBusGroup()).addListener(event -> keys.forEach(event::register));
    }
}
