package org.sawiq.collins.mc.ui;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.sawiq.collins.client.net.ClientConnection;
import org.sawiq.collins.client.sync.WallClock;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.mc.local.LocalScreens;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.model.ScreenState;
import org.sawiq.collins.protocol.model.ServerFeature;
import org.sawiq.collins.protocol.packet.ResultCode;
import org.sawiq.collins.protocol.packet.clientbound.ClientboundPackets;

/** Where an editor's changes go: the server for server screens, the local store for personal ones. */
public interface ScreenEditing {

    record Result(ResultCode code, String messageKey) {
    }

    Optional<ScreenState> current(ScreenId id);

    /** Time base of the screen's timeline (server time or local time). */
    long nowMs();

    CompletableFuture<Result> perform(ScreenId id, long expectedRevision, ScreenAction action);

    /** Personal screens can be shared through a chat invitation. */
    boolean isPersonal();

    /** Whether a player who may not change the media can ask an approver to show a link. */
    boolean canRequestShare();

    CompletableFuture<Result> requestShare(ScreenId id, MediaRef media);

    static ScreenEditing server(ClientConnection connection) {
        return new ScreenEditing() {
            @Override
            public Optional<ScreenState> current(ScreenId id) {
                return connection.screens().get(id);
            }

            @Override
            public long nowMs() {
                return connection.clockSync().serverTime(WallClock.nowMs());
            }

            @Override
            public CompletableFuture<Result> perform(ScreenId id, long expectedRevision, ScreenAction action) {
                return answered(connection.perform(id, expectedRevision, action));
            }

            @Override
            public boolean isPersonal() {
                return false;
            }

            @Override
            public boolean canRequestShare() {
                return connection.features().contains(ServerFeature.REQUEST_SHARES);
            }

            @Override
            public CompletableFuture<Result> requestShare(ScreenId id, MediaRef media) {
                return answered(connection.requestShare(id, media));
            }
        };
    }

    /** The server's answer, or a "no answer" failure when the request timed out or the connection closed. */
    private static CompletableFuture<Result> answered(CompletableFuture<ClientboundPackets.ActionResult> request) {
        return request.handle((answer, error) -> error == null
                ? new Result(answer.result(), answer.messageKey())
                : new Result(ResultCode.RATE_LIMITED, "collins.error.no_answer"));
    }

    static ScreenEditing local(LocalScreens screens) {
        return new ScreenEditing() {
            @Override
            public Optional<ScreenState> current(ScreenId id) {
                return screens.find(id).map(ScreenState::of);
            }

            @Override
            public long nowMs() {
                return System.currentTimeMillis();
            }

            @Override
            public CompletableFuture<Result> perform(ScreenId id, long expectedRevision, ScreenAction action) {
                var outcome = screens.apply(id, expectedRevision, action);
                return CompletableFuture.completedFuture(new Result(outcome.code(), outcome.messageKey()));
            }

            @Override
            public boolean isPersonal() {
                return true;
            }

            @Override
            public boolean canRequestShare() {
                return false;
            }

            @Override
            public CompletableFuture<Result> requestShare(ScreenId id, MediaRef media) {
                return CompletableFuture.completedFuture(new Result(ResultCode.UNSUPPORTED, ""));
            }
        };
    }
}
