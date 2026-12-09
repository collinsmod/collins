package org.sawiq.collins.mc.ui;

import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import org.sawiq.collins.domain.screen.FitMode;
import org.sawiq.collins.domain.screen.ScreenSettings;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.playback.ScreenPlayer;
import org.sawiq.collins.protocol.action.ActionKind;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.model.ScreenState;

/**
 * One screen as the controls see it: its latest state, what this player may do with it, and the actions behind
 * the buttons. Shared by the editor deck and the fullscreen view.
 */
final class ScreenControl {

    private final ScreenEditing editing;
    private final Set<ActionKind> allowed;
    private ScreenState state;

    ScreenControl(ScreenEditing editing, ScreenState state, Set<ActionKind> allowed) {
        this.editing = editing;
        this.state = state;
        this.allowed = Set.copyOf(allowed);
    }

    ScreenEditing editing() {
        return editing;
    }

    /** The newest known state; call once per frame before reading it. */
    ScreenState refresh() {
        editing.current(state.id()).ifPresent(latest -> {
            if (latest.revision() > state.revision()) {
                state = latest;
            }
        });
        return state;
    }

    ScreenState state() {
        return state;
    }

    boolean allows(ActionKind kind) {
        return allowed.contains(kind);
    }

    Optional<ScreenPlayer> player() {
        return CollinsClient.get().flatMap(CollinsClient::playback).flatMap(p -> p.player(state.id()));
    }

    boolean isLive() {
        return player().flatMap(ScreenPlayer::resolved).map(r -> r.live()).orElse(false);
    }

    long positionMs() {
        var timeline = state.timeline();
        long position = timeline.positionAt(editing.nowMs());
        return timeline.hasKnownDuration() ? Math.min(position, timeline.durationMs()) : position;
    }

    /** 0 while the length is unknown. */
    long durationMs() {
        return state.timeline().hasKnownDuration() ? state.timeline().durationMs() : 0;
    }

    void togglePause(Consumer<ScreenEditing.Result> onResult) {
        perform(state.timeline().paused() ? new ScreenAction.Play() : new ScreenAction.Pause(), onResult);
    }

    void seekBy(long deltaMs, Consumer<ScreenEditing.Result> onResult) {
        seekTo(positionMs() + deltaMs, onResult);
    }

    void seekTo(long targetMs, Consumer<ScreenEditing.Result> onResult) {
        long target = Math.max(0, targetMs);
        if (state.timeline().hasKnownDuration()) {
            target = Math.min(target, state.timeline().durationMs());
        }
        perform(new ScreenAction.Seek(target), onResult);
    }

    void setVolume(double volume, Consumer<ScreenEditing.Result> onResult) {
        float rounded = Math.round(Math.clamp(volume, 0, ScreenSettings.MAX_VOLUME) * 20) / 20f;
        if (rounded != state.settings().volume()) {
            perform(new ScreenAction.SetSettings(state.settings().withVolume(rounded)), onResult);
        }
    }

    void cycleFit(Consumer<ScreenEditing.Result> onResult) {
        FitMode[] fits = FitMode.values();
        ScreenSettings settings = state.settings();
        perform(new ScreenAction.SetSettings(settings.withFit(fits[(settings.fit().ordinal() + 1) % fits.length])), onResult);
    }

    /** Sends {@code action} with the revision shown; {@code onResult} runs on the client thread. */
    void perform(ScreenAction action, Consumer<ScreenEditing.Result> onResult) {
        Minecraft minecraft = Minecraft.getInstance();
        editing.perform(state.id(), state.revision(), action)
                .thenAccept(result -> minecraft.execute(() -> onResult.accept(result)));
    }
}
