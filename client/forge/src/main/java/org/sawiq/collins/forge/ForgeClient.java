package org.sawiq.collins.forge;

import io.netty.buffer.Unpooled;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.versions.mcp.MCPVersion;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.LoaderBridge;

/** Client half: wires Forge events to the shared {@link CollinsClient}. */
final class ForgeClient {

    private ForgeClient() {
    }

    static void init(String version, FMLJavaModLoadingContext context) {
        CollinsClient client = CollinsClient.init(new Bridge(version));
        CollinsForge.setClientSink(client::onPayload);

        ForgeClientEvents.register(client);
        ForgeClientEvents.registerKeys(context, client.keys().all());
        ForgeWorldRender.register(client);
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
