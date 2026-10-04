package org.sawiq.collins.forge;

import io.netty.buffer.Unpooled;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.SystemMessageReceivedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.versions.mcp.MCPVersion;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.LoaderBridge;
import org.sawiq.collins.mc.local.LocalCommands;

/** Client half: wires Forge events to the shared {@link CollinsClient}. */
final class ForgeClient {

    private ForgeClient() {
    }

    static void init(String version) {
        CollinsClient client = CollinsClient.init(new Bridge(version));
        CollinsForge.setClientSink(client::onPayload);

        ClientPlayerNetworkEvent.LoggingIn.BUS.addListener(event -> client.onJoin());
        ClientPlayerNetworkEvent.LoggingOut.BUS.addListener(event -> client.onDisconnect());
        TickEvent.ClientTickEvent.Pre.BUS.addListener(event -> client.beforeTick());
        TickEvent.ClientTickEvent.Post.BUS.addListener(event -> client.tick());
        ForgeWorldRender.register(client);
        RegisterClientCommandsEvent.BUS.addListener(event -> event.getDispatcher().register(
                new LocalCommands<CommandSourceStack>(client, CommandSourceStack::sendSystemMessage).build()));
        ClientChatReceivedEvent.Player.BUS.addListener(event -> !client.allowChatMessage(
                event.getBoundChatType().name().getString(), event.getMessage().getString()));
        SystemMessageReceivedEvent.BUS.addListener(event ->
                !event.isOverlay() && !client.allowChatMessage(null, event.getMessage().getString()));
    }

    private record Bridge(String version) implements LoaderBridge {
        @Override
        public void sendToServer(byte[] packet) {
            if (serverHasCollins()) {
                CollinsForge.CHANNEL.send(new FriendlyByteBuf(Unpooled.wrappedBuffer(packet)), PacketDistributor.SERVER.noArg());
            }
        }

        @Override
        public boolean serverHasCollins() {
            ClientPacketListener connection = Minecraft.getInstance().getConnection();
            return connection != null && CollinsForge.canSend(connection.getConnection());
        }

        @Override
        public String loaderName() {
            return "forge";
        }

        @Override
        public String modVersion() {
            return version;
        }

        @Override
        public String minecraftVersion() {
            // ModList went fully static in Forge 26.x; MCPVersion reads the same value on every version.
            return MCPVersion.getMCVersion();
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
