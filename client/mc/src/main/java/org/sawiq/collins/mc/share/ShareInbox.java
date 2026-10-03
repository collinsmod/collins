package org.sawiq.collins.mc.share;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.client.net.ClientConnection;
import org.sawiq.collins.domain.media.MediaUrlPolicy;
import org.sawiq.collins.mc.compat.McCompat;
import org.sawiq.collins.protocol.packet.clientbound.ClientboundPackets;

/**
 * Share requests waiting for this player's answer, for players the server lets approve them.
 *
 * <p>Each request shows once in chat with Approve and Decline buttons; the server closes it for everyone when
 * someone answers or it expires. Client thread only.
 */
public final class ShareInbox {

    /** The server caps pending requests too; this only bounds what a misbehaving server could make us keep. */
    private static final int MAX_PENDING = 16;

    private final Supplier<Optional<ClientConnection>> connection;
    private final Map<UUID, ClientboundPackets.ShareRequested> pending = new LinkedHashMap<>();
    private final MediaUrlPolicy urlPolicy = new MediaUrlPolicy(true);

    public ShareInbox(Supplier<Optional<ClientConnection>> connection) {
        this.connection = connection;
    }

    public void onRequested(ClientboundPackets.ShareRequested request) {
        if (pending.containsKey(request.shareId())) {
            return;
        }
        if (pending.size() >= MAX_PENDING) {
            pending.remove(pending.keySet().iterator().next());
        }
        pending.put(request.shareId(), request);
        String id = request.shareId().toString();
        Component approve = McCompat.commandButton(Component.translatable("collins.share.approve"),
                "/collinsc share approve " + id, ChatFormatting.GREEN);
        Component decline = McCompat.commandButton(Component.translatable("collins.share.decline"),
                "/collinsc share decline " + id, ChatFormatting.RED);
        Component line = Component.translatable("collins.share.request", request.requesterName(), hostOf(request.media().url()),
                request.screenName()).copy().append(" ").append(approve).append(" ").append(decline);
        Minecraft.getInstance().gui.getChat().addMessage(line);
    }

    public void onClosed(UUID shareId) {
        pending.remove(shareId);
    }

    /** Answers a request from a chat button; returns feedback for the player. */
    public Component answer(UUID shareId, boolean approve) {
        Optional<ClientConnection> current = connection.get();
        if (pending.remove(shareId) == null || current.isEmpty()) {
            return Component.translatable("collins.share.gone");
        }
        current.get().answerShare(shareId, approve);
        return Component.translatable(approve ? "collins.share.approving" : "collins.share.declining");
    }

    public void clear() {
        pending.clear();
    }

    private String hostOf(String url) {
        return urlPolicy.check(url) instanceof MediaUrlPolicy.Accepted accepted ? accepted.host() : "?";
    }
}
