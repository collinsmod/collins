package org.sawiq.collins.fabric;

import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.LoaderBridge;
import org.sawiq.collins.mc.compat.CollinsPayload;
import org.sawiq.collins.mc.compat.McCompat;
import org.sawiq.collins.mc.local.LocalCommands;

/** Client entrypoint: wires Fabric events to the shared {@link CollinsClient}. */
public final class CollinsFabricClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        CollinsClient client = CollinsClient.init(new Bridge());
        client.keys().all().forEach(FabricCompat::registerKey);

        ClientPlayNetworking.registerGlobalReceiver(CollinsPayload.TYPE, (payload, context) -> client.onPayload(payload.data()));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, minecraft) -> client.onJoin());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, minecraft) -> client.onDisconnect());
        FabricCompat.onCollinsChannelRegistered(client::onChannelsChanged);
        ClientTickEvents.START_CLIENT_TICK.register(minecraft -> client.beforeTick());
        ClientTickEvents.END_CLIENT_TICK.register(minecraft -> client.tick());
        FabricWorldRender.register(client);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> dispatcher.register(
                new LocalCommands<FabricClientCommandSource>(client, FabricClientCommandSource::sendFeedback).build()));
        ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signed, sender, params, time) ->
                client.allowChatMessage(sender == null ? null : McCompat.profileName(sender), message.getString()));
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
            return FabricLoader.getInstance().getModContainer("minecraft")
                    .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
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
