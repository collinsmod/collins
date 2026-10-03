package org.sawiq.collins.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.protocol.model.ScreenState;

class ClientScreensTest {

    private final ClientScreens screens = new ClientScreens();
    private final List<String> events = new ArrayList<>();
    private final ScreenState base = ScreenState.of(Screen.create("wall", UUID.randomUUID(), "minecraft:overworld",
            ScreenBounds.of(new BlockPos(0, 64, 0), new BlockPos(3, 66, 0), Facing.SOUTH), 0).nextRevision());

    ClientScreensTest() {
        screens.addListener(new ScreenListener() {
            @Override
            public void onScreenChanged(ScreenState previous, ScreenState current) {
                events.add("changed " + current.revision());
            }

            @Override
            public void onScreenRemoved(ScreenId id) {
                events.add("removed");
            }

            @Override
            public void onScreensReset() {
                events.add("reset");
            }
        });
    }

    @Test
    void olderRevisionsNeverOverwriteNewerOnes() {
        ScreenState newer = base.withTimeline(5, base.timeline(), MediaRef.of("https://a.example/new.mp4"));
        screens.applyUpsert(newer);

        screens.applyUpsert(base);

        assertEquals(5, screens.get(base.id()).orElseThrow().revision());
        assertEquals(List.of("changed 5"), events);
    }

    @Test
    void timelineForUnknownScreenAsksForResync() {
        assertFalse(screens.applyTimeline(ScreenId.random(), 3, MediaRef.NONE, base.timeline()));
    }

    @Test
    void timelineUpdatesKnownScreen() {
        screens.applyUpsert(base);

        assertTrue(screens.applyTimeline(base.id(), 2, MediaRef.of("https://a.example/x.mp4"), base.timeline().play(10)));

        assertEquals("https://a.example/x.mp4", screens.get(base.id()).orElseThrow().media().url());
    }

    @Test
    void replacingSnapshotResetsFirst() {
        screens.applyUpsert(base);
        events.clear();

        screens.applySnapshot(true, List.of());

        assertEquals(List.of("reset"), events);
        assertTrue(screens.all().isEmpty());
    }
}
