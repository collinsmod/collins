package org.sawiq.collins.protocol.action;

import org.sawiq.collins.domain.access.AccessLevel;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.playback.Playlist;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.protocol.ProtocolException;
import org.sawiq.collins.protocol.model.ModelCodecs;
import org.sawiq.collins.protocol.wire.WireReader;
import org.sawiq.collins.protocol.wire.WireWriter;

/** Encodes actions as {@code [kind id][payload]}. */
public final class ScreenActionCodec {

    private static final long MAX_SEEK_MS = 7L * 24 * 60 * 60 * 1000;

    private ScreenActionCodec() {
    }

    public static void write(WireWriter out, ScreenAction action) {
        out.writeVarInt(action.kind().wireId());
        switch (action) {
            case ScreenAction.SetMedia a -> ModelCodecs.writeMedia(out, a.media());
            case ScreenAction.Seek a -> out.writeVarLong(a.positionMs());
            case ScreenAction.SetLoop a -> out.writeBoolean(a.loop());
            case ScreenAction.SetMode a -> out.writeVarInt(a.mode().wireId());
            case ScreenAction.SetAccess a -> out.writeVarInt(a.access().wireId());
            case ScreenAction.SetSettings a -> ModelCodecs.writeSettings(out, a.settings());
            case ScreenAction.Rename a -> out.writeString(a.name(), Screen.MAX_NAME_LENGTH);
            case ScreenAction.PlaylistAdd a -> ModelCodecs.writeMedia(out, a.media());
            case ScreenAction.PlaylistRemove a -> out.writeVarInt(a.index());
            case ScreenAction.PlaylistMove a -> out.writeVarInt(a.from()).writeVarInt(a.to());
            case ScreenAction.PlaylistJump a -> out.writeVarInt(a.index());
            case ScreenAction.PlaylistOptions a -> out.writeBoolean(a.loop()).writeBoolean(a.autoAdvance());
            case ScreenAction.Play a -> { }
            case ScreenAction.Pause a -> { }
            case ScreenAction.Stop a -> { }
            case ScreenAction.PlaylistClear a -> { }
            case ScreenAction.Delete a -> { }
        }
    }

    public static ScreenAction read(WireReader in) {
        int id = in.readVarInt();
        ActionKind kind = ActionKind.fromWireId(id);
        if (kind == null) {
            throw new ProtocolException("Unknown action " + id);
        }
        int maxIndex = Playlist.MAX_ENTRIES - 1;
        return switch (kind) {
            case SET_MEDIA -> new ScreenAction.SetMedia(ModelCodecs.readMedia(in));
            case PLAY -> new ScreenAction.Play();
            case PAUSE -> new ScreenAction.Pause();
            case STOP -> new ScreenAction.Stop();
            case SEEK -> {
                long position = in.readNonNegativeVarLong();
                if (position > MAX_SEEK_MS) {
                    throw new ProtocolException("Seek target too large");
                }
                yield new ScreenAction.Seek(position);
            }
            case SET_LOOP -> new ScreenAction.SetLoop(in.readBoolean());
            case SET_MODE -> new ScreenAction.SetMode(PlaybackMode.fromWireId(in.readVarInt()));
            case SET_ACCESS -> new ScreenAction.SetAccess(AccessLevel.fromWireId(in.readVarInt()));
            case SET_SETTINGS -> new ScreenAction.SetSettings(ModelCodecs.readSettings(in));
            case RENAME -> new ScreenAction.Rename(in.readString(Screen.MAX_NAME_LENGTH));
            case PLAYLIST_ADD -> new ScreenAction.PlaylistAdd(ModelCodecs.readMedia(in));
            case PLAYLIST_REMOVE -> new ScreenAction.PlaylistRemove(in.readBoundedVarInt(0, maxIndex));
            case PLAYLIST_MOVE -> new ScreenAction.PlaylistMove(in.readBoundedVarInt(0, maxIndex), in.readBoundedVarInt(0, maxIndex));
            case PLAYLIST_JUMP -> new ScreenAction.PlaylistJump(in.readBoundedVarInt(0, maxIndex));
            case PLAYLIST_CLEAR -> new ScreenAction.PlaylistClear();
            case PLAYLIST_OPTIONS -> new ScreenAction.PlaylistOptions(in.readBoolean(), in.readBoolean());
            case DELETE -> new ScreenAction.Delete();
        };
    }
}
