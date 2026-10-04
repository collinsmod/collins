package org.sawiq.collins.mc.compat;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.sawiq.collins.protocol.ProtocolVersion;

/**
 * Raw bytes on the {@code collins:main} channel. The bytes are exactly a Collins protocol packet, with no extra
 * framing, so a Paper plugin sees the same data through plugin messaging.
 */
public record CollinsPayload(byte[] data) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<CollinsPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(ProtocolVersion.CHANNEL_NAMESPACE, ProtocolVersion.CHANNEL_PATH));

    public static final StreamCodec<FriendlyByteBuf, CollinsPayload> CODEC = StreamCodec.of(
            (buf, payload) -> buf.writeBytes(payload.data()),
            buf -> {
                byte[] data = new byte[buf.readableBytes()];
                buf.readBytes(data);
                return new CollinsPayload(data);
            });

    @Override
    public Type<CollinsPayload> type() {
        return TYPE;
    }

    /** True when a channel list from the server contains ours. */
    public static boolean isCollinsChannel(Object channelId) {
        return TYPE.id().equals(channelId);
    }
}
