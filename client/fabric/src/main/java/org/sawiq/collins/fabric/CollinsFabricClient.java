package org.sawiq.collins.fabric;

import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.C2SPlayChannelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.world.InteractionResult;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.LoaderBridge;
import org.sawiq.collins.mc.compat.CollinsPayload;
import org.sawiq.collins.mc.local.LocalCommands;

/** Client entrypoint: wires Fabric events to the shared {@link CollinsClient}. */
public final class CollinsFabricClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        CollinsClient client = CollinsClient.init(new Bridge());

        ClientPlayNetworking.registerGlobalReceiver(CollinsPayload.TYPE, (payload, context) -> client.onPayload(payload.data()));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, minecraft) -> client.onJoin());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, minecraft) -> client.onDisconnect());
        C2SPlayChannelEvents.REGISTER.register((handler, sender, minecraft, channels) -> {
            if (channels.stream().anyMatch(CollinsPayload::isCollinsChannel)) {
                client.onChannelsChanged();
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(minecraft -> client.tick());
        FabricWorldRender.register(client);
        UseBlockCallback.EVENT.register((player, level, hand, hit) ->
                level.isClientSide() && client.onUse() ? InteractionResult.SUCCESS : InteractionResult.PASS);
        UseItemCallback.EVENT.register((player, level, hand) ->
                level.isClientSide() && client.onUse() ? InteractionResult.SUCCESS : InteractionResult.PASS);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> dispatcher.register(
                new LocalCommands<FabricClientCommandSource>(client, FabricClientCommandSource::sendFeedback).build()));
        ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signed, sender, params, time) ->
                client.allowChatMessage(sender == null ? null : sender.name(), message.getString()));
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> overlay || client.allowChatMessage(null, message.getString()));
    }

    private static final class Bridge implements LoaderBridge {
        @Override
        public void sendToServer(byte[] packet) {
            if (ClientPlayNetworking.canSend(CollinsPayload.TYPE)) {
                ClientPlayNetworking.send(new CollinsPayload(packet));
            }
        }

        @Override
        public boolean serverHasCollins() {
            return ClientPlayNetworking.canSend(CollinsPayload.TYPE);
        }

        @Override
        public String loaderName() {
            return "fabric";
        }

        @Override
        public String modVersion() {
            return FabricLoader.getInstance().getModContainer("collins")
                    .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
        }

        @Override
        public String minecraftVersion() {
            return SharedConstants.getCurrentVersion().name();
        }

        @Override
        public Path configDirectory() {
            return FabricLoader.getInstance().getConfigDir();
        }

        @Override
        public Path gameDirectory() {
            return FabricLoader.getInstance().getGameDir();
        }
    }
}
