package org.sawiq.collins.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.sawiq.collins.domain.access.Actor;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.server.TestActors;
import org.sawiq.collins.server.config.ServerRules;
import org.sawiq.collins.server.screen.ScreenService;

class CollinsCommandsTest {

    /** Minimal command source: a player standing south of the wall, looking at configurable blocks. */
    private static final class Source {
        final TestActors.FakePlayer player = TestActors.admin();
        BlockPos target;
        final List<String> replies = new ArrayList<>();
    }

    private final ScreenService screens = new ScreenService(ServerRules.DEFAULTS, () -> 1_000);
    private final CommandDispatcher<Source> dispatcher = new CommandDispatcher<>();
    private final Source source = new Source();

    CollinsCommandsTest() {
        CommandBridge<Source> bridge = new CommandBridge<>() {
            @Override
            public Actor actor(Source s) {
                return s.player;
            }

            @Override
            public String locale(Source s) {
                return "ru_ru";
            }

            @Override
            public Optional<Location> location(Source s) {
                return Optional.of(new Location(TestActors.OVERWORLD, 2, 65, 6));
            }

            @Override
            public Optional<BlockPos> targetBlock(Source s) {
                return Optional.ofNullable(s.target);
            }

            @Override
            public void reply(Source s, String message, boolean isError) {
                s.replies.add(message);
            }

            @Override
            public Optional<String> reload() {
                return Optional.empty();
            }
        };
        dispatcher.getRoot().addChild(new CollinsCommands<>(() -> screens, () -> null, new SelectionStore(), bridge).build("collins"));
    }

    private void run(String command) throws CommandSyntaxException {
        dispatcher.execute(command, source);
    }

    @Test
    void selectAndCreateAScreenFacingThePlayer() throws CommandSyntaxException {
        source.target = new BlockPos(0, 64, 0);
        run("collins pos1");
        source.target = new BlockPos(5, 67, 0);
        run("collins pos2");
        run("collins create \"Кинозал 1\"");

        Screen screen = screens.findByName("кинозал 1").orElseThrow();
        assertEquals(Facing.SOUTH, screen.bounds().facing());
        assertEquals(6, screen.bounds().widthBlocks());
        assertTrue(source.replies.getLast().contains("Кинозал 1"));
    }

    @Test
    void urlAndSeekGoThroughTheService() throws CommandSyntaxException {
        screens.create(source.player, "wall", TestActors.OVERWORLD, TestActors.WALL);

        run("collins url wall https://rutube.ru/video/0123456789abcdef0123456789abcdef/");
        run("collins seek wall 1:30");

        Screen screen = screens.findByName("wall").orElseThrow();
        assertEquals("https://rutube.ru/video/0123456789abcdef0123456789abcdef/", screen.media().url());
        assertEquals(90_000, screen.timeline().positionMs());
    }

    @Test
    void rejectedUrlIsExplainedInTheSendersLanguage() throws CommandSyntaxException {
        screens.create(source.player, "wall", TestActors.OVERWORLD, TestActors.WALL);

        run("collins url wall https://127.0.0.1/x.mp4");

        assertEquals("Ссылки на локальные и внутренние адреса запрещены.", source.replies.getLast());
    }

    @Test
    void creatingFromAThickSelectionFails() throws CommandSyntaxException {
        source.target = new BlockPos(0, 64, 0);
        run("collins pos1");
        source.target = new BlockPos(3, 66, 2);
        run("collins pos2");
        run("collins create box");

        assertTrue(screens.findByName("box").isEmpty());
        assertEquals("Выделите плоскую область толщиной в один блок.", source.replies.getLast());
    }

    @Test
    void timeParserAcceptsCommonFormats() {
        assertEquals(90_000, TimeParser.parseMillis("90").orElseThrow());
        assertEquals(3_723_000, TimeParser.parseMillis("1:02:03").orElseThrow());
        assertTrue(TimeParser.parseMillis("1:99").isEmpty());
        assertTrue(TimeParser.parseMillis("abc").isEmpty());
    }
}
