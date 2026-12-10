package org.sawiq.collins.server.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.sawiq.collins.server.TestActors.OVERWORLD;
import static org.sawiq.collins.server.TestActors.WALL;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.packet.ResultCode;
import org.sawiq.collins.server.TestActors;
import org.sawiq.collins.server.config.ServerRules;

class ScreenServiceTest {

    private final AtomicLong now = new AtomicLong(1_000_000);
    private final ScreenService service = new ScreenService(ServerRules.DEFAULTS, now::get);
    private final List<ScreenEvent> events = new ArrayList<>();
    private final TestActors.FakePlayer admin = TestActors.admin();

    ScreenServiceTest() {
        service.addListener(events::add);
    }

    private Screen createScreen() {
        return service.create(admin, "cinema", OVERWORLD, WALL).screen().orElseThrow();
    }

    @Test
    void createRejectsDuplicateNamesAndOverlaps() {
        createScreen();
        ScreenBounds elsewhere = ScreenBounds.of(new BlockPos(100, 64, 0), new BlockPos(103, 66, 0), Facing.SOUTH);

        assertEquals("collins.error.name_taken", service.create(admin, "CINEMA", OVERWORLD, elsewhere).messageKey());
        assertEquals("collins.error.overlap", service.create(admin, "other", OVERWORLD, WALL).messageKey());
        assertTrue(service.create(admin, "other", "minecraft:the_nether", WALL).isSuccess());
    }

    @Test
    void playerLimitAppliesWithoutBypass() {
        TestActors.FakePlayer builder = TestActors.player(Permission.SCREEN_CREATE);
        ServerRules oneScreen = new ServerRules(false, List.of(), 32, 1, 0, 48, 30);
        service.updateRules(oneScreen);

        assertTrue(service.create(builder, "first", OVERWORLD, WALL).isSuccess());
        ScreenBounds elsewhere = ScreenBounds.of(new BlockPos(100, 64, 0), new BlockPos(103, 66, 0), Facing.SOUTH);
        assertEquals("collins.error.screen_limit", service.create(builder, "second", OVERWORLD, elsewhere).messageKey());
    }

    @Test
    void staleRevisionIsRejectedWithCurrentState() {
        Screen screen = createScreen();
        service.apply(admin, screen.id(), screen.revision(), new ScreenAction.Rename("renamed"));

        ActionOutcome outcome = service.apply(admin, screen.id(), screen.revision(), new ScreenAction.Rename("again"));

        assertEquals(ResultCode.CONFLICT, outcome.code());
        assertEquals("renamed", outcome.screen().orElseThrow().name());
    }

    @Test
    void settingMediaRestartsTimelineAndBroadcastsTimelineEvent() {
        Screen screen = createScreen();
        events.clear();

        ActionOutcome outcome = service.apply(admin, screen.id(), ScreenService.ANY_REVISION,
                new ScreenAction.SetMedia(MediaRef.of("https://vkvideo.ru/video-1_2")));

        Screen changed = outcome.screen().orElseThrow();
        assertFalse(changed.timeline().paused());
        assertEquals(screen.revision() + 1, changed.revision());
        assertTrue(events.getFirst() instanceof ScreenEvent.TimelineChanged);
    }

    @Test
    void privateAddressesAreRefused() {
        Screen screen = createScreen();

        ActionOutcome outcome = service.apply(admin, screen.id(), ScreenService.ANY_REVISION,
                new ScreenAction.SetMedia(MediaRef.of("https://192.168.0.10/movie.mp4")));

        assertEquals(ResultCode.INVALID, outcome.code());
        assertEquals("collins.error.url.host_not_public", outcome.messageKey());
    }

    @Test
    void serversNeverAcceptLocalFiles() {
        Screen screen = createScreen();

        ActionOutcome outcome = service.apply(admin, screen.id(), ScreenService.ANY_REVISION,
                new ScreenAction.SetMedia(MediaRef.of("file:///C:/Users/me/film.mp4")));

        assertEquals(ResultCode.INVALID, outcome.code());
        assertEquals("collins.error.url.scheme_not_allowed", outcome.messageKey());
    }

    @Test
    void domainAllowlistIsEnforced() {
        service.updateRules(new ServerRules(false, List.of("youtube.com"), 32, 8, 0, 48, 30));
        Screen screen = createScreen();

        assertTrue(service.apply(admin, screen.id(), ScreenService.ANY_REVISION,
                new ScreenAction.SetMedia(MediaRef.of("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))).isSuccess());
        assertEquals(ResultCode.FORBIDDEN, service.apply(admin, screen.id(), ScreenService.ANY_REVISION,
                new ScreenAction.SetMedia(MediaRef.of("https://example.com/a.mp4"))).code());
    }

    @Test
    void withoutPermissionNothingChanges() {
        Screen screen = createScreen();
        TestActors.FakePlayer stranger = TestActors.player();

        ActionOutcome outcome = service.apply(stranger, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.Stop());

        assertEquals(ResultCode.FORBIDDEN, outcome.code());
        assertEquals(screen, service.find(screen.id()).orElseThrow());
    }

    @Test
    void finishedPlaylistEntryAdvancesOnTick() {
        Screen screen = createScreen();
        service.apply(admin, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.PlaylistAdd(MediaRef.of("https://a.example/1.mp4")));
        service.apply(admin, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.PlaylistAdd(MediaRef.of("https://a.example/2.mp4")));
        service.apply(admin, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.PlaylistJump(0));
        service.reportDuration(screen.id(), "https://a.example/1.mp4", 10_000);

        now.addAndGet(10_500);
        service.tick();

        Screen after = service.find(screen.id()).orElseThrow();
        assertEquals("https://a.example/2.mp4", after.media().url());
        assertEquals(1, after.playlist().currentIndex());
        assertEquals(0, after.timeline().positionAt(now.get()));
    }

    @Test
    void finishedMediaWithoutPlaylistPausesAtEnd() {
        Screen screen = createScreen();
        service.apply(admin, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.SetMedia(MediaRef.of("https://a.example/1.mp4")));
        service.reportDuration(screen.id(), "https://a.example/1.mp4", 5_000);

        now.addAndGet(6_000);
        service.tick();

        Screen after = service.find(screen.id()).orElseThrow();
        assertTrue(after.timeline().paused());
        assertEquals(5_000, after.timeline().positionMs());
    }

    private Screen playing(String url) {
        Screen screen = createScreen();
        service.apply(admin, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.SetMedia(MediaRef.of(url)));
        return screen;
    }

    private static ScreenService.DurationReporter viewer(long n, boolean alone) {
        return new ScreenService.DurationReporter(new java.util.UUID(0, n), false, alone);
    }

    @Test
    void oneViewerCannotSetTheDurationWhileOthersWatch() {
        Screen screen = playing("https://a.example/1.mp4");

        service.reportDuration(screen.id(), "https://a.example/1.mp4", 1, viewer(1, false));
        service.reportDuration(screen.id(), "https://a.example/1.mp4", 1, viewer(1, false));

        assertFalse(service.find(screen.id()).orElseThrow().timeline().hasKnownDuration());
    }

    @Test
    void twoViewersThatAgreeSetTheDuration() {
        Screen screen = playing("https://a.example/1.mp4");

        service.reportDuration(screen.id(), "https://a.example/1.mp4", 600_000, viewer(1, false));
        service.reportDuration(screen.id(), "https://a.example/1.mp4", 600_400, viewer(2, false));

        assertEquals(600_400, service.find(screen.id()).orElseThrow().timeline().durationMs());
    }

    @Test
    void viewersThatDisagreeSetNothing() {
        Screen screen = playing("https://a.example/1.mp4");

        service.reportDuration(screen.id(), "https://a.example/1.mp4", 1_000, viewer(1, false));
        service.reportDuration(screen.id(), "https://a.example/1.mp4", 600_000, viewer(2, false));

        assertFalse(service.find(screen.id()).orElseThrow().timeline().hasKnownDuration());
    }

    @Test
    void aControllerCorrectsADurationViewersSet() {
        Screen screen = playing("https://a.example/1.mp4");
        service.reportDuration(screen.id(), "https://a.example/1.mp4", 2_000, viewer(1, true));

        service.reportDuration(screen.id(), "https://a.example/1.mp4", 600_000,
                new ScreenService.DurationReporter(new java.util.UUID(0, 9), true, false));

        assertEquals(600_000, service.find(screen.id()).orElseThrow().timeline().durationMs());
    }

    @Test
    void aTrustedDurationIsNotReplacedByViewers() {
        Screen screen = playing("https://a.example/1.mp4");
        service.reportDuration(screen.id(), "https://a.example/1.mp4", 600_000);

        service.reportDuration(screen.id(), "https://a.example/1.mp4", 1_000, viewer(1, true));

        assertEquals(600_000, service.find(screen.id()).orElseThrow().timeline().durationMs());
    }

    @Test
    void durationReportForReplacedMediaIsIgnored() {
        Screen screen = createScreen();
        service.apply(admin, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.SetMedia(MediaRef.of("https://a.example/new.mp4")));

        service.reportDuration(screen.id(), "https://a.example/old.mp4", 5_000);

        assertFalse(service.find(screen.id()).orElseThrow().timeline().hasKnownDuration());
    }

    @Test
    void broadcastModeForcesLoopAndNeedsPermission() {
        Screen screen = createScreen();
        TestActors.FakePlayer editor = TestActors.player(Permission.SCREEN_EDIT);
        Screen owned = service.create(TestActors.admin(), "x", "minecraft:end", WALL).screen().orElseThrow();

        assertEquals(ResultCode.FORBIDDEN, service.apply(editor, owned.id(), ScreenService.ANY_REVISION,
                new ScreenAction.SetMode(PlaybackMode.BROADCAST)).code());
        Screen broadcast = service.apply(admin, screen.id(), ScreenService.ANY_REVISION,
                new ScreenAction.SetMode(PlaybackMode.BROADCAST)).screen().orElseThrow();
        assertTrue(broadcast.timeline().loop());
    }

    @Test
    void deleteRemovesScreenAndEmitsEvent() {
        Screen screen = createScreen();
        events.clear();

        assertTrue(service.apply(admin, screen.id(), ScreenService.ANY_REVISION, new ScreenAction.Delete()).isSuccess());

        assertTrue(service.find(screen.id()).isEmpty());
        assertTrue(events.getFirst() instanceof ScreenEvent.Removed);
    }
}
