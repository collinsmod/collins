package org.sawiq.collins.mc.playback;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.sawiq.collins.client.screen.ScreenListener;
import org.sawiq.collins.domain.screen.FitMode;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.mc.compat.QuadDrawer;
import org.sawiq.collins.mc.compat.WorldCanvas;
import org.sawiq.collins.mc.render.Quad;
import org.sawiq.collins.mc.render.ScreenGeometry;
import org.sawiq.collins.protocol.model.ScreenState;

/**
 * Owns a {@link ScreenPlayer} per known screen and decides which ones may decode.
 *
 * <p>Only the most important screens get a decoder: those within reach, ranked by how much of the view they
 * cover. Everything else keeps its last picture without using CPU or network. All methods run on the client
 * thread.
 */
public final class PlaybackManager implements ScreenListener, AutoCloseable {

    private static final int BLACK = 0xFF000000;
    private static final int LOADING = 0xFF101014;
    private static final int FAILED = 0xFF2A0E12;
    private static final int ERROR_MARK = 0xFFE5574F;
    /** Screens up to this many times the decode distance stay warm instead of closing at once. */
    private static final double WARM_REACH = 1.25;
    /** Screens whose timelines are this close show the same moment and can share one session. */
    private static final long SAME_MOMENT_MS = 250;

    /** Limits that come from the player's settings. */
    public record Budget(int maxActive, double maxDistance) {
    }

    /** Where the player is looking from. */
    public record Viewer(String dimension, double x, double y, double z, double fovDegrees, int windowHeight) {
    }

    private final PlayerContext context;
    private final Map<ScreenId, ScreenPlayer> players = new HashMap<>();
    private Budget budget;
    /** Screens that show their leader's picture instead of decoding themselves; rebuilt every tick. */
    private final Map<ScreenPlayer, ScreenPlayer> following = new HashMap<>();
    private final Set<ScreenPlayer> uploaded = new HashSet<>();

    public PlaybackManager(PlayerContext context, Budget budget) {
        this.context = context;
        this.budget = budget;
    }

    public void setBudget(Budget budget) {
        this.budget = budget;
    }

    public Optional<ScreenPlayer> player(ScreenId id) {
        return Optional.ofNullable(players.get(id));
    }

    public List<ScreenPlayer> players() {
        return List.copyOf(players.values());
    }

    @Override
    public void onScreenChanged(ScreenState previous, ScreenState current) {
        ScreenPlayer player = players.get(current.id());
        if (player == null) {
            players.put(current.id(), new ScreenPlayer(context, current));
        } else {
            player.update(current);
        }
    }

    @Override
    public void onScreenRemoved(ScreenId id) {
        ScreenPlayer player = players.remove(id);
        following.remove(player);
        following.values().removeIf(leader -> leader == player);
        if (player != null) {
            player.close();
        }
    }

    @Override
    public void onScreensReset() {
        following.clear();
        players.values().forEach(ScreenPlayer::close);
        players.clear();
    }

    /**
     * Picks the active screens and advances every player. Call once per client tick.
     *
     * <p>Screens are ranked by how much of the view they can cover. The best {@code maxActive} within reach
     * play; the next ones, and screens just walked out of reach, stay warm so turning back is instant.
     */
    public void tick(Viewer viewer) {
        record Candidate(ScreenPlayer player, double distance, double score) {
        }
        double warmDistance = budget.maxDistance() * WARM_REACH;
        List<Candidate> candidates = new ArrayList<>();
        for (ScreenPlayer player : players.values()) {
            double distance = distanceTo(player.geometry(), viewer);
            boolean here = player.screen().dimension().equals(viewer.dimension());
            if (!here || distance > warmDistance || !player.screen().media().isPresent()) {
                continue;
            }
            double area = player.geometry().widthBlocks() * player.geometry().heightBlocks();
            candidates.add(new Candidate(player, distance, area / Math.max(1, distance * distance)));
        }
        candidates.sort(Comparator.comparingDouble(Candidate::score).reversed());
        Map<ScreenPlayer, ScreenPlayer.Activity> activity = new HashMap<>();
        following.clear();
        List<ScreenPlayer> leaders = new ArrayList<>();
        int active = 0;
        int warm = 0;
        for (ScreenPlayer player : players.values()) {
            if (player.isFullscreen() && player.screen().media().isPresent() && budget.maxActive() > 0) {
                activity.put(player, ScreenPlayer.Activity.ACTIVE);
                leaders.add(player);
                active++;
            }
        }
        for (Candidate candidate : candidates) {
            ScreenPlayer player = candidate.player();
            if (activity.containsKey(player)) {
                continue;
            }
            Optional<ScreenPlayer> leader = leaders.stream().filter(l -> showSameThing(l, player)).findFirst();
            if (leader.isPresent()) {
                following.put(player, leader.get());
                continue;
            }
            leaders.add(player);
            if (candidate.distance() <= budget.maxDistance() && active < budget.maxActive()) {
                activity.put(player, ScreenPlayer.Activity.ACTIVE);
                active++;
            } else if (warm < budget.maxActive()) {
                activity.put(player, ScreenPlayer.Activity.WARM);
                warm++;
            }
        }
        double pixelsPerBlockAtOne = viewer.windowHeight() / (2 * Math.tan(Math.toRadians(viewer.fovDegrees()) / 2));
        for (ScreenPlayer player : players.values()) {
            double distance = Math.max(1, distanceTo(player.geometry(), viewer));
            try {
                player.tick(activity.getOrDefault(player, ScreenPlayer.Activity.OFF), pixelsPerBlockAtOne / distance);
            } catch (RuntimeException e) {
                // One broken screen must not take the game down with it; it shows as failed and retries later.
                player.failOnError(e);
            }
        }
        for (ScreenPlayer player : players.values()) {
            if (!following.containsKey(player)) {
                player.placeAudio(viewer.x(), viewer.y(), viewer.z(), nearestShowing(player, viewer));
            }
        }
    }

    /**
     * Whether {@code other} would show exactly what {@code leader} decodes: the same link, and the same moment of
     * it (or both live). Such screens share one session and one texture instead of each holding a decoder.
     */
    private boolean showSameThing(ScreenPlayer leader, ScreenPlayer other) {
        ScreenState a = leader.screen();
        ScreenState b = other.screen();
        if (other.isFullscreen() || !a.media().url().equals(b.media().url()) || !a.dimension().equals(b.dimension())) {
            return false;
        }
        if (leader.resolved().map(r -> r.live()).orElse(false)) {
            return true;
        }
        long apart = a.timeline().positionAt(context.nowMs(a)) - b.timeline().positionAt(context.nowMs(b));
        return a.timeline().paused() == b.timeline().paused() && Math.abs(apart) <= SAME_MOMENT_MS;
    }

    /** Where the leader's sound comes from: the point of its own or a follower's screen closest to the player. */
    private ScreenGeometry nearestShowing(ScreenPlayer leader, Viewer viewer) {
        ScreenGeometry best = leader.geometry();
        double bestDistance = distanceTo(best, viewer);
        for (Map.Entry<ScreenPlayer, ScreenPlayer> entry : following.entrySet()) {
            if (entry.getValue() == leader) {
                double distance = distanceTo(entry.getKey().geometry(), viewer);
                if (distance < bestDistance) {
                    best = entry.getKey().geometry();
                    bestDistance = distance;
                }
            }
        }
        return best;
    }

    /** Uploads due frames and draws every screen within {@code maxDistance}. Render thread. */
    public void render(WorldCanvas canvas, String dimension, double cameraX, double cameraY,
                       double cameraZ, double maxDistance) {
        for (ScreenPlayer player : players.values()) {
            if (!player.screen().dimension().equals(dimension)) {
                continue;
            }
            ScreenGeometry geometry = player.geometry();
            double[] center = geometry.center();
            double dx = center[0] - cameraX;
            double dy = center[1] - cameraY;
            double dz = center[2] - cameraZ;
            if (dx * dx + dy * dy + dz * dz > maxDistance * maxDistance) {
                continue;
            }
            ScreenPlayer source = following.getOrDefault(player, player);
            try {
                if (uploaded.add(source)) {
                    source.uploadFrame();
                }
                drawScreen(canvas, player, source, cameraX, cameraY, cameraZ);
            } catch (RuntimeException e) {
                source.failOnError(e);
            }
        }
        uploaded.clear();
    }

    /** Draws {@code player}'s screen with the picture and state of {@code source}, its leader or itself. */
    private void drawScreen(WorldCanvas canvas, ScreenPlayer player, ScreenPlayer source, double cameraX, double cameraY,
                            double cameraZ) {
        ScreenGeometry geometry = player.geometry();
        var texture = source.texture();
        if (!texture.hasPicture() || !player.screen().media().isPresent()) {
            int color = switch (source.phase()) {
                case FAILED -> FAILED;
                case RESOLVING, OPENING -> LOADING;
                case IDLE, PLAYING -> BLACK;
            };
            QuadDrawer.drawSolid(canvas, geometry.fullQuad(cameraX, cameraY, cameraZ), color);
            if (source.isLoading()) {
                drawLoadingDots(canvas, geometry, cameraX, cameraY, cameraZ);
            } else if (source.phase() == ScreenPlayer.Phase.FAILED) {
                drawErrorMark(canvas, geometry, cameraX, cameraY, cameraZ);
            }
            return;
        }
        FitMode fit = player.screen().settings().fit();
        Quad picture = geometry.pictureQuad(fit, texture.width(), texture.height(), cameraX, cameraY, cameraZ);
        QuadDrawer.drawTextured(canvas, texture, picture, player.screen().settings().brightness());
        for (Quad bar : geometry.letterboxBars(fit, texture.width(), texture.height(), cameraX, cameraY, cameraZ)) {
            QuadDrawer.drawSolid(canvas, bar, BLACK);
        }
    }

    /** Three dots that brighten one after another, sized by the screen's height. */
    private static void drawLoadingDots(WorldCanvas canvas, ScreenGeometry geometry, double cameraX, double cameraY,
                                        double cameraZ) {
        double size = Math.min(0.06 * geometry.heightBlocks(), 0.35);
        double du = size / geometry.widthBlocks();
        double dv = size / geometry.heightBlocks();
        double phase = (System.currentTimeMillis() % 1200) / 1200.0;
        for (int i = 0; i < 3; i++) {
            double u = 0.5 + (i - 1) * du * 2.2 - du / 2;
            double wave = Math.max(0, Math.sin((phase - i * 0.18) * Math.PI * 2));
            int shade = (int) (70 + 160 * wave);
            int color = 0xFF000000 | shade << 16 | shade << 8 | Math.min(255, shade + 20);
            QuadDrawer.drawSolid(canvas, geometry.overlay(u, 0.5 - dv / 2, u + du, 0.5 + dv / 2, cameraX, cameraY, cameraZ), color);
        }
    }

    /** An exclamation mark in the middle of a screen that cannot play. */
    private static void drawErrorMark(WorldCanvas canvas, ScreenGeometry geometry, double cameraX, double cameraY,
                                      double cameraZ) {
        double unit = Math.min(0.05 * geometry.heightBlocks(), 0.3);
        double du = unit / geometry.widthBlocks();
        double dv = unit / geometry.heightBlocks();
        double left = 0.5 - du / 2;
        QuadDrawer.drawSolid(canvas, geometry.overlay(left, 0.5 - dv * 1.5, left + du, 0.5 + dv * 3, cameraX, cameraY, cameraZ), ERROR_MARK);
        QuadDrawer.drawSolid(canvas, geometry.overlay(left, 0.5 - dv * 3.5, left + du, 0.5 - dv * 2.5, cameraX, cameraY, cameraZ), ERROR_MARK);
    }

    private static double distanceTo(ScreenGeometry geometry, Viewer viewer) {
        double[] point = geometry.closestPoint(viewer.x(), viewer.y(), viewer.z());
        double dx = point[0] - viewer.x();
        double dy = point[1] - viewer.y();
        double dz = point[2] - viewer.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    @Override
    public void close() {
        onScreensReset();
    }
}
