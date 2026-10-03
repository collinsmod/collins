package org.sawiq.collins.protocol.packet.clientbound;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.Playlist;
import org.sawiq.collins.domain.playback.Timeline;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.protocol.action.ActionKind;
import org.sawiq.collins.protocol.model.ModelCodecs;
import org.sawiq.collins.protocol.model.ScreenState;
import org.sawiq.collins.protocol.model.ServerFeature;
import org.sawiq.collins.protocol.packet.Packet;
import org.sawiq.collins.protocol.packet.ResultCode;
import org.sawiq.collins.protocol.wire.WireReader;
import org.sawiq.collins.protocol.wire.WireWriter;

/** Server-to-client messages. Bodies only; ids are assigned in {@link org.sawiq.collins.protocol.packet.PacketCodec}. */
public final class ClientboundPackets {

    public static final int MAX_SCREENS_PER_SNAPSHOT = 256;
    private static final int MAX_KEY = 128;
    private static final int MAX_ARG = 256;
    private static final int MAX_ARGS = 8;

    private ClientboundPackets() {
    }

    /**
     * @param features          what this player may do globally (create screens, open the admin menu)
     * @param maxVideoHeight    server-wide quality cap in pixels, {@code 0} for none
     */
    public record Welcome(int protocolVersion, String serverVersion, Set<ServerFeature> features, int maxVideoHeight,
                          long serverTimeMs) implements Packet {

        public Welcome {
            features = Set.copyOf(features);
        }

        public void write(WireWriter out) {
            out.writeVarInt(protocolVersion).writeString(serverVersion, 64);
            out.writeVarLong(ServerFeature.toMask(features));
            out.writeVarInt(maxVideoHeight).writeVarLong(serverTimeMs);
        }

        public static Welcome read(WireReader in) {
            return new Welcome(in.readVarInt(), in.readString(64), ServerFeature.fromMask(in.readVarLong()),
                    in.readBoundedVarInt(0, 8640), in.readNonNegativeVarLong());
        }
    }

    public record ClockPong(int nonce, long clientTimeMs, long serverTimeMs) implements Packet {

        public void write(WireWriter out) {
            out.writeVarInt(nonce).writeVarLong(clientTimeMs).writeVarLong(serverTimeMs);
        }

        public static ClockPong read(WireReader in) {
            return new ClockPong(in.readVarInt(), in.readNonNegativeVarLong(), in.readNonNegativeVarLong());
        }
    }

    /**
     * A batch of screens. The first batch after joining or switching dimension has {@code replaceAll} set and
     * tells the client to forget everything it knew; later batches only add.
     */
    public record ScreenSnapshot(boolean replaceAll, List<ScreenState> screens) implements Packet {

        public ScreenSnapshot {
            screens = List.copyOf(screens);
            if (screens.size() > MAX_SCREENS_PER_SNAPSHOT) {
                throw new IllegalArgumentException("Split snapshots into batches of " + MAX_SCREENS_PER_SNAPSHOT);
            }
        }

        public void write(WireWriter out) {
            out.writeBoolean(replaceAll).writeVarInt(screens.size());
            for (ScreenState screen : screens) {
                ModelCodecs.writeScreenState(out, screen);
            }
        }

        public static ScreenSnapshot read(WireReader in) {
            boolean replaceAll = in.readBoolean();
            int count = in.readBoundedVarInt(0, MAX_SCREENS_PER_SNAPSHOT);
            List<ScreenState> screens = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                screens.add(ModelCodecs.readScreenState(in));
            }
            return new ScreenSnapshot(replaceAll, screens);
        }
    }

    public record ScreenUpsert(ScreenState screen) implements Packet {

        public void write(WireWriter out) {
            ModelCodecs.writeScreenState(out, screen);
        }

        public static ScreenUpsert read(WireReader in) {
            return new ScreenUpsert(ModelCodecs.readScreenState(in));
        }
    }

    public record ScreenRemoved(ScreenId screen) implements Packet {

        public void write(WireWriter out) {
            ModelCodecs.writeScreenId(out, screen);
        }

        public static ScreenRemoved read(WireReader in) {
            return new ScreenRemoved(ModelCodecs.readScreenId(in));
        }
    }

    /** Lightweight update for play/pause/seek/media changes; everything else arrives as an upsert. */
    public record TimelineUpdate(ScreenId screen, long revision, MediaRef media, Timeline timeline) implements Packet {

        public void write(WireWriter out) {
            ModelCodecs.writeScreenId(out, screen);
            out.writeVarLong(revision);
            ModelCodecs.writeMedia(out, media);
            ModelCodecs.writeTimeline(out, timeline);
        }

        public static TimelineUpdate read(WireReader in) {
            return new TimelineUpdate(ModelCodecs.readScreenId(in), in.readNonNegativeVarLong(), ModelCodecs.readMedia(in),
                    ModelCodecs.readTimeline(in));
        }
    }

    /**
     * Answer to an open-editor request. On anything but {@link ResultCode#OK} only the code is meaningful.
     *
     * @param allowedActions what this player may do on this screen right now; the server re-checks every action
     */
    public record EditorOpened(int requestId, ResultCode result, Optional<EditorView> view) implements Packet {

        public record EditorView(ScreenState screen, Playlist playlist, Set<ActionKind> allowedActions) {
            public EditorView {
                allowedActions = Set.copyOf(allowedActions);
            }
        }

        public static EditorOpened denied(int requestId, ResultCode result) {
            return new EditorOpened(requestId, result, Optional.empty());
        }

        public void write(WireWriter out) {
            out.writeVarInt(requestId).writeVarInt(result.wireId());
            out.writeBoolean(view.isPresent());
            view.ifPresent(v -> {
                ModelCodecs.writeScreenState(out, v.screen());
                ModelCodecs.writePlaylist(out, v.playlist());
                out.writeVarLong(ActionKind.toMask(v.allowedActions()));
            });
        }

        public static EditorOpened read(WireReader in) {
            int requestId = in.readVarInt();
            ResultCode result = ResultCode.fromWireId(in.readVarInt());
            if (!in.readBoolean()) {
                return new EditorOpened(requestId, result, Optional.empty());
            }
            ScreenState screen = ModelCodecs.readScreenState(in);
            Playlist playlist = ModelCodecs.readPlaylist(in);
            Set<ActionKind> allowed = ActionKind.fromMask(in.readVarLong());
            return new EditorOpened(requestId, result, Optional.of(new EditorView(screen, playlist, allowed)));
        }
    }

    /** @param messageKey translation key explaining a failure, empty on success */
    public record ActionResult(int requestId, ResultCode result, String messageKey) implements Packet {

        public void write(WireWriter out) {
            out.writeVarInt(requestId).writeVarInt(result.wireId()).writeString(messageKey, MAX_KEY);
        }

        public static ActionResult read(WireReader in) {
            return new ActionResult(in.readVarInt(), ResultCode.fromWireId(in.readVarInt()), in.readString(MAX_KEY));
        }
    }

    /** Fresh playlist for an open editor after it changed. */
    public record PlaylistUpdate(ScreenId screen, long revision, Playlist playlist) implements Packet {

        public void write(WireWriter out) {
            ModelCodecs.writeScreenId(out, screen);
            out.writeVarLong(revision);
            ModelCodecs.writePlaylist(out, playlist);
        }

        public static PlaylistUpdate read(WireReader in) {
            return new PlaylistUpdate(ModelCodecs.readScreenId(in), in.readNonNegativeVarLong(), ModelCodecs.readPlaylist(in));
        }
    }

    /** Shown to players allowed to approve shares; expires on its own at {@code expiresAtMs} server time. */
    public record ShareRequested(java.util.UUID shareId, String requesterName, ScreenId screen, String screenName,
                                 MediaRef media, long expiresAtMs) implements Packet {

        public void write(WireWriter out) {
            out.writeUuid(shareId).writeString(requesterName, 32);
            ModelCodecs.writeScreenId(out, screen);
            out.writeString(screenName, org.sawiq.collins.domain.screen.Screen.MAX_NAME_LENGTH);
            ModelCodecs.writeMedia(out, media);
            out.writeVarLong(expiresAtMs);
        }

        public static ShareRequested read(WireReader in) {
            return new ShareRequested(in.readUuid(), in.readString(32), ModelCodecs.readScreenId(in),
                    in.readString(org.sawiq.collins.domain.screen.Screen.MAX_NAME_LENGTH), ModelCodecs.readMedia(in),
                    in.readNonNegativeVarLong());
        }
    }

    /** Removes a share request from approvers' lists once it was answered or expired. */
    public record ShareClosed(java.util.UUID shareId) implements Packet {

        public void write(WireWriter out) {
            out.writeUuid(shareId);
        }

        public static ShareClosed read(WireReader in) {
            return new ShareClosed(in.readUuid());
        }
    }

    /** A message for the player, localized on the client from {@code key}. */
    public record Notice(String key, List<String> args) implements Packet {

        public Notice {
            args = List.copyOf(args);
        }

        public void write(WireWriter out) {
            out.writeString(key, MAX_KEY).writeVarInt(args.size());
            for (String arg : args) {
                out.writeString(arg, MAX_ARG);
            }
        }

        public static Notice read(WireReader in) {
            String key = in.readString(MAX_KEY);
            int count = in.readBoundedVarInt(0, MAX_ARGS);
            List<String> args = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                args.add(in.readString(MAX_ARG));
            }
            return new Notice(key, args);
        }
    }
}
