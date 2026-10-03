package org.sawiq.collins.client.invite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.ScreenBounds;

class InviteCodecTest {

    private final Invite invite = new Invite(123456789L, "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "minecraft:overworld",
            ScreenBounds.of(new BlockPos(-120, 64, 3050), new BlockPos(-113, 68, 3050), Facing.NORTH), 61_000, false, 1_790_000_000L);

    @Test
    void roundTripsThroughAChatLine() {
        String token = InviteCodec.encode(invite).orElseThrow();
        String chat = "<Steve> [Collins] Смотри со мной: " + token + " (нужен мод Collins)";

        assertEquals(invite, InviteCodec.find(chat).orElseThrow());
        assertTrue(chat.length() <= 256, "line is " + chat.length() + " chars");
    }

    @Test
    void tooLongLinksDoNotProduceAToken() {
        StringBuilder path = new StringBuilder();
        Random random = new Random(1);
        for (int i = 0; i < 400; i++) {
            path.append((char) ('a' + random.nextInt(26)));
        }
        String longUrl = "https://example.com/" + path;
        Invite big = new Invite(1, longUrl, "minecraft:overworld", invite.bounds(), 0, false, 0);

        assertTrue(InviteCodec.encode(big).isEmpty());
    }

    @Test
    void catchUpUsesTheSendTime() {
        assertEquals(61_000 + 5_000, invite.positionAt(1_790_000_005_000L));
    }

    @Test
    void garbageNeverThrows() {
        Random random = new Random(7);
        for (int i = 0; i < 5_000; i++) {
            byte[] bytes = new byte[random.nextInt(120)];
            random.nextBytes(bytes);
            String token = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            InviteCodec.find("x " + InviteCodec.PREFIX + token);
        }
        assertTrue(InviteCodec.find("no token here").isEmpty());
    }
}
