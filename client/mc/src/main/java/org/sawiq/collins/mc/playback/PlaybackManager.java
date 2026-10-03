package org.sawiq.collins.mc.playback;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.renderer.MultiBufferSource;
import org.sawiq.collins.client.screen.ScreenListener;
import org.sawiq.collins.domain.screen.FitMode;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.mc.compat.QuadDrawer;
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

    /** Limits that come from the player's settings. */
    public record Budget(int maxActive, double maxDistance) {
    }

    /** Where the player is looking from. */
    public record Viewer(String dimension, double x, double y, double z, double fovDegrees, int windowHeight) {
    }

    private final PlayerContext context;
    private final Map<ScreenId, ScreenPlayer> players = new HashMap<>();
    private Budget budget;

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
        if (player != null) {
            player.close();
        }
    }

    @Override
    public void onScreensReset() {
        players.values().forEach(ScreenPlayer::close);
        players.clear();
    }

    /** Picks the active screens and advances every player. Call once per client tick. */
    public void tick(Viewer viewer) {
        record Candidate(ScreenPlayer player, double distance, double score) {
        }
        List<Candidate> candidates = new ArrayList<>();
        for (ScreenPlayer player : players.values()) {
            double distance = distanceTo(player.geometry(), viewer);
            boolean here = player.screen().dimension().equals(viewer.dimension());
            if (!here || distance > budget.maxDistance() || !player.screen().media().isPresent()) {
                continue;
            }
            double area = player.geometry().widthBlocks() * player.geometry().heightBlocks();
            candidates.add(new Candidate(player, distance, area / Math.max(1, distance * distance)));
        }
        candidates.sort(Comparator.comparingDouble(Candidate::score).reversed());
        Set<ScreenPlayer> active = new HashSet<>();
        for (int i = 0; i < Math.min(budget.maxActive(), candidates.size()); i++) {
            active.add(candidates.get(i).player());
        }
        double pixelsPerBlockAtOne = viewer.windowHeight() / (2 * Math.tan(Math.toRadians(viewer.fovDegrees()) / 2));
        for (ScreenPlayer player : players.values()) {
            double distance = Math.max(1, distanceTo(player.geometry(), viewer));
            player.tick(active.contains(player), pixelsPerBlockAtOne / distance);
            player.placeAudio(viewer.x(), viewer.y(), viewer.z());
        }
    }

    /** Uploads due frames and draws every screen within {@code maxDistance}. Render thread. */
    public void render(PoseStack poses, MultiBufferSource buffers, String dimension, double cameraX, double cameraY,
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
            player.uploadFrame();
            drawScreen(poses, buffers, player, cameraX, cameraY, cameraZ);
        }
    }

    private void drawScreen(PoseStack poses, MultiBufferSource buffers, ScreenPlayer player, double cameraX, double cameraY,
                            double cameraZ) {
        ScreenGeometry geometry = player.geometry();
        var texture = player.texture();
        if (!texture.hasPicture() || !player.screen().media().isPresent()) {
            int color = switch (player.phase()) {
                case FAILED -> FAILED;
                case RESOLVING, OPENING -> LOADING;
                case IDLE, PLAYING -> BLACK;
            };
            QuadDrawer.drawSolid(poses, buffers, geometry.fullQuad(cameraX, cameraY, cameraZ), color);
            return;
        }
        FitMode fit = player.screen().settings().fit();
        Quad picture = geometry.pictureQuad(fit, texture.width(), texture.height(), cameraX, cameraY, cameraZ);
        QuadDrawer.drawTextured(poses, buffers, texture, picture, player.screen().settings().brightness());
        for (Quad bar : geometry.letterboxBars(fit, texture.width(), texture.height(), cameraX, cameraY, cameraZ)) {
            QuadDrawer.drawSolid(poses, buffers, bar, BLACK);
        }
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
