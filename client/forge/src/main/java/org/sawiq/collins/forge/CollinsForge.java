package org.sawiq.collins.forge;

import io.netty.buffer.Unpooled;
import java.util.function.Consumer;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.network.CustomPayloadEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.network.ChannelBuilder;
import net.minecraftforge.network.EventNetworkChannel;
import org.sawiq.collins.mc.compat.CollinsPayload;

/**
 * Mod entrypoint: opens the Collins channel and starts the server half and, on clients, the client half.
 *
 * <p>The channel carries raw Collins packets with no Forge framing, so the same bytes work with the Paper
 * plugin and with Fabric and NeoForge servers.
 */
@Mod("collins")
public final class CollinsForge {

    /** Optional, so Collins players can join servers without it and the other way round. */
    static final EventNetworkChannel CHANNEL = ChannelBuilder.named(CollinsPayload.TYPE.id())
            .optional()
            .eventNetworkChannel();

    private static volatile Consumer<byte[]> clientSink = bytes -> { };

    public CollinsForge(FMLJavaModLoadingContext context) {
        String version = context.getContainer().getModInfo().getVersion().toString();
        CHANNEL.addListener(CollinsForge::onPayload);
        ForgeServerSide.init(version);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ForgeClient.init(version, context);
        }
    }

    static void setClientSink(Consumer<byte[]> sink) {
        clientSink = sink;
    }

    static boolean canSend(Connection connection) {
        return connection != null && CHANNEL.isRemotePresent(connection);
    }

    static void send(byte[] packet, Connection connection) {
        CHANNEL.send(new FriendlyByteBuf(Unpooled.wrappedBuffer(packet)), connection);
    }

    private static void onPayload(CustomPayloadEvent event) {
        CustomPayloadEvent.Context context = event.getSource();
        if (!(event.getPayload() instanceof FriendlyByteBuf buffer)) {
            return;
        }
        byte[] data = new byte[buffer.readableBytes()];
        buffer.readBytes(data);
        if (context.isServerSide()) {
            var player = context.getSender();
            // Checked here on the network thread, so a flood never fills the server's task queue.
            if (ForgeServerSide.admit(player)) {
                context.enqueueWork(() -> ForgeServerSide.onPacket(player, data));
            }
        } else {
            context.enqueueWork(() -> clientSink.accept(data));
        }
        context.setPacketHandled(true);
    }
}
