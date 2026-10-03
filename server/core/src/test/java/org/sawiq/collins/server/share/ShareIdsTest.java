package org.sawiq.collins.server.share;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.server.TestActors;

class ShareIdsTest {

    private static final Screen SCREEN = Screen.create("hall", UUID.randomUUID(), TestActors.OVERWORLD, TestActors.WALL, 1);

    private static ShareService.ShareRequest request(String id) {
        return new ShareService.ShareRequest(UUID.fromString(id), UUID.randomUUID(), "Steve", SCREEN,
                MediaRef.of("https://example.org/a.mp4"), 0);
    }

    @Test
    void shortIdIsAPrefixThatFindsTheRequest() {
        ShareService.ShareRequest only = request("1234abcd-0000-0000-0000-000000000000");
        String typed = ShareIds.shortId(only.id());

        assertEquals("1234abcd", typed);
        assertEquals(only, ShareIds.find(List.of(only), typed).orElseThrow());
        assertEquals(only, ShareIds.find(List.of(only), only.id().toString()).orElseThrow());
    }

    @Test
    void ambiguousOrTooShortPrefixesMatchNothing() {
        List<ShareService.ShareRequest> pending = List.of(request("1234abcd-0000-0000-0000-000000000000"),
                request("1234ffff-0000-0000-0000-000000000000"));

        assertTrue(ShareIds.find(pending, "1234").isEmpty());
        assertTrue(ShareIds.find(pending, "123").isEmpty());
        assertEquals("1234ffff", ShareIds.shortId(ShareIds.find(pending, "1234F").orElseThrow().id()));
    }
}
