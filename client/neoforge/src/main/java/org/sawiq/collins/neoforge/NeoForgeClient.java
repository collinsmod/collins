package org.sawiq.collins.neoforge;

import java.nio.file.Path;
import net.neoforged.fml.ModList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.CommandSourceStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.LoaderBridge;
import org.sawiq.collins.mc.compat.CollinsPayload;
import org.sawiq.collins.mc.local.LocalCommands;

/** Client half: wires NeoForge events to the shared {@link CollinsClient}. */
final class NeoForgeClient {

    private NeoForgeClient() {
    }

    static void init(IEventBus modBus, String version) {
        CollinsClient client = CollinsClient.init(new Bridge(version));

        modBus.addListener((RegisterClientPayloadHandlersEvent event) ->
                event.register(CollinsPayload.TYPE, (payload, context) -> client.onPayload(payload.data())));

        IEventBus bus = NeoForge.EVENT_BUS;
        bus.addListener((ClientPlayerNetworkEvent.LoggingIn event) -> {
            NeoForgeCompat.announceChannel();
            client.onJoin();
        });
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> client.onDisconnect());
        bus.addListener((ClientTickEvent.Pre event) -> client.beforeTick());
        bus.addListener((ClientTickEvent.Post event) -> client.tick());
        NeoForgeWorldRender.register(bus, client);
        bus.addListener((RegisterClientCommandsEvent event) -> event.getDispatcher().register(
                new LocalCommands<CommandSourceStack>(client, CommandSourceStack::sendSystemMessage).build()));
        bus.addListener((ClientChatReceivedEvent event) -> {
            if (event instanceof ClientChatReceivedEvent.System system && system.isOverlay()) {
                return;
            }
            String sender = event.isSystem() || event.getBoundChatType() == null ? null
                    : event.getBoundChatType().name().getString();
            if (!client.allowChatMessage(sender, event.getMessage().getString())) {
                event.setCanceled(true);
            }
        });
    }

    private record Bridge(String version) implements LoaderBridge {
        @Override
        public void sendToServer(byte[] packet) {
            if (serverHasCollins()) {
                ClientPacketDistributor.sendToServer(new CollinsPayload(packet));
            }
        }

        @Override
        public boolean serverHasCollins() {
            ClientPacketListener connection = Minecraft.getInstance().getConnection();
            return connection != null && connection.hasChannel(CollinsPayload.TYPE);
        }

        @Override
        public String loaderName() {
            return "neoforge";
        }

        @Override
        public String modVersion() {
            return version;
        }

        @Override
        public String minecraftVersion() {
            return ModList.get().getModContainerById("minecraft")
                    .map(c -> c.getModInfo().getVersion().toString()).orElse("unknown");
        }

        @Override
        public Path configDirectory() {
            return FMLPaths.CONFIGDIR.get();
        }

        @Override
        public Path gameDirectory() {
            return FMLPaths.GAMEDIR.get();
        }
    }
}
