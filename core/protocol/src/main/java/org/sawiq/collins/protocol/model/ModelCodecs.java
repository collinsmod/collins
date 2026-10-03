package org.sawiq.collins.protocol.model;

import java.util.ArrayList;
import java.util.List;
import org.sawiq.collins.domain.access.AccessLevel;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.media.MediaUrlPolicy;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.playback.Playlist;
import org.sawiq.collins.domain.playback.Timeline;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.FitMode;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.domain.screen.ScreenSettings;
import org.sawiq.collins.protocol.ProtocolException;
import org.sawiq.collins.protocol.wire.WireReader;
import org.sawiq.collins.protocol.wire.WireWriter;

/**
 * Wire encoding of domain values. Field order is part of the protocol: new fields are only ever appended.
 *
 * <p>Domain constructors validate invariants; their exceptions are converted into {@link ProtocolException}
 * so malformed input never escapes as an unexpected runtime error.
 */
public final class ModelCodecs {

    private static final int MAX_COORDINATE = 30_000_000;

    private ModelCodecs() {
    }

    public static void writeScreenId(WireWriter out, ScreenId id) {
        out.writeUuid(id.value());
    }

    public static ScreenId readScreenId(WireReader in) {
        return new ScreenId(in.readUuid());
    }

    public static void writeMedia(WireWriter out, MediaRef media) {
        out.writeString(media.url(), MediaUrlPolicy.MAX_URL_LENGTH);
        out.writeString(media.title(), MediaRef.MAX_TITLE_LENGTH);
    }

    public static MediaRef readMedia(WireReader in) {
        String url = in.readString(MediaUrlPolicy.MAX_URL_LENGTH);
        String title = in.readString(MediaRef.MAX_TITLE_LENGTH);
        return new MediaRef(url, title);
    }

    public static void writeTimeline(WireWriter out, Timeline timeline) {
        out.writeVarLong(timeline.positionMs());
        out.writeVarLong(timeline.anchorMs());
        out.writeBoolean(timeline.paused());
        out.writeVarLong(timeline.durationMs());
        out.writeBoolean(timeline.loop());
        out.writeVarInt(timeline.epoch());
    }

    public static Timeline readTimeline(WireReader in) {
        long position = in.readNonNegativeVarLong();
        long anchor = in.readNonNegativeVarLong();
        boolean paused = in.readBoolean();
        long duration = in.readNonNegativeVarLong();
        boolean loop = in.readBoolean();
        int epoch = in.readVarInt();
        return new Timeline(position, anchor, paused, duration, loop, epoch);
    }

    public static void writeSettings(WireWriter out, ScreenSettings settings) {
        out.writeFloat(settings.volume());
        out.writeVarInt(settings.hearRadius());
        out.writeFloat(settings.brightness());
        out.writeVarInt(settings.fit().wireId());
        out.writeVarInt(settings.maxVideoHeight());
    }

    public static ScreenSettings readSettings(WireReader in) {
        float volume = in.readFloat();
        int radius = in.readBoundedVarInt(ScreenSettings.MIN_HEAR_RADIUS, ScreenSettings.MAX_HEAR_RADIUS);
        float brightness = in.readFloat();
        FitMode fit = FitMode.fromWireId(in.readVarInt());
        int maxHeight = in.readBoundedVarInt(0, ScreenSettings.MAX_VIDEO_HEIGHT);
        return new ScreenSettings(volume, radius, brightness, fit, maxHeight);
    }

    public static void writeBounds(WireWriter out, ScreenBounds bounds) {
        writeBlockPos(out, bounds.min());
        writeBlockPos(out, bounds.max());
        out.writeVarInt(bounds.facing().wireId());
    }

    public static ScreenBounds readBounds(WireReader in) {
        BlockPos min = readBlockPos(in);
        BlockPos max = readBlockPos(in);
        int facingId = in.readBoundedVarInt(0, Facing.values().length - 1);
        try {
            ScreenBounds bounds = ScreenBounds.of(min, max, Facing.fromWireId(facingId));
            if (!bounds.isWithinSizeLimit(ScreenBounds.MAX_SIDE_BLOCKS)) {
                throw new ProtocolException("Screen larger than " + ScreenBounds.MAX_SIDE_BLOCKS + " blocks");
            }
            return bounds;
        } catch (IllegalArgumentException e) {
            throw new ProtocolException("Invalid screen bounds", e);
        }
    }

    private static void writeBlockPos(WireWriter out, BlockPos pos) {
        out.writeSignedVarLong(pos.x());
        out.writeSignedVarLong(pos.y());
        out.writeSignedVarLong(pos.z());
    }

    private static BlockPos readBlockPos(WireReader in) {
        return new BlockPos(readCoordinate(in), readCoordinate(in), readCoordinate(in));
    }

    private static int readCoordinate(WireReader in) {
        long value = in.readSignedVarLong();
        if (Math.abs(value) > MAX_COORDINATE) {
            throw new ProtocolException("Coordinate out of world: " + value);
        }
        return (int) value;
    }

    public static void writeScreenState(WireWriter out, ScreenState state) {
        writeScreenId(out, state.id());
        out.writeVarLong(state.revision());
        out.writeString(state.name(), Screen.MAX_NAME_LENGTH);
        out.writeUuid(state.owner());
        out.writeString(state.dimension(), Screen.MAX_DIMENSION_LENGTH);
        writeBounds(out, state.bounds());
        out.writeVarInt(state.mode().wireId());
        out.writeVarInt(state.access().wireId());
        writeMedia(out, state.media());
        writeSettings(out, state.settings());
        writeTimeline(out, state.timeline());
        ScreenState.PlaylistInfo playlist = state.playlist();
        out.writeVarInt(playlist.size());
        out.writeVarInt(playlist.currentIndex() + 1);
        out.writeBoolean(playlist.loop());
        out.writeBoolean(playlist.autoAdvance());
    }

    public static ScreenState readScreenState(WireReader in) {
        try {
            ScreenId id = readScreenId(in);
            long revision = in.readNonNegativeVarLong();
            String name = in.readString(Screen.MAX_NAME_LENGTH);
            var owner = in.readUuid();
            String dimension = in.readString(Screen.MAX_DIMENSION_LENGTH);
            ScreenBounds bounds = readBounds(in);
            PlaybackMode mode = PlaybackMode.fromWireId(in.readVarInt());
            AccessLevel access = AccessLevel.fromWireId(in.readVarInt());
            MediaRef media = readMedia(in);
            ScreenSettings settings = readSettings(in);
            Timeline timeline = readTimeline(in);
            int size = in.readBoundedVarInt(0, Playlist.MAX_ENTRIES);
            int current = in.readBoundedVarInt(0, size) - 1;
            boolean loop = in.readBoolean();
            boolean autoAdvance = in.readBoolean();
            if (!Screen.isValidName(name) || dimension.isEmpty()) {
                throw new ProtocolException("Invalid screen name or dimension");
            }
            return new ScreenState(id, revision, name, owner, dimension, bounds, mode, access, media, settings, timeline,
                    new ScreenState.PlaylistInfo(size, current, loop, autoAdvance));
        } catch (IllegalArgumentException e) {
            throw new ProtocolException("Invalid screen state", e);
        }
    }

    public static void writePlaylist(WireWriter out, Playlist playlist) {
        out.writeVarInt(playlist.entries().size());
        for (MediaRef entry : playlist.entries()) {
            writeMedia(out, entry);
        }
        out.writeVarInt(playlist.currentIndex() + 1);
        out.writeBoolean(playlist.loop());
        out.writeBoolean(playlist.autoAdvance());
    }

    public static Playlist readPlaylist(WireReader in) {
        int size = in.readBoundedVarInt(0, Playlist.MAX_ENTRIES);
        List<MediaRef> entries = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            entries.add(readMedia(in));
        }
        int current = in.readBoundedVarInt(0, size) - 1;
        return new Playlist(entries, current, in.readBoolean(), in.readBoolean());
    }
}
