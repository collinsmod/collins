package org.sawiq.collins.mc.ui;

import java.net.URI;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.McCompat;
import org.sawiq.collins.mc.compat.UiCanvas;
import org.sawiq.collins.mc.playback.ScreenPlayer;
import org.sawiq.collins.mc.ui.kit.BoothScreen;
import org.sawiq.collins.mc.ui.kit.Button;
import org.sawiq.collins.mc.ui.kit.Theme;
import org.sawiq.collins.mc.ui.kit.Widget;
import org.sawiq.collins.protocol.model.ScreenState;

/**
 * Every screen in the player's dimension, nearest first. A row opens that screen's editor; the server decides
 * whether it is close enough, except for admins, who may control any screen from here.
 */
public final class ScreensScreen extends BoothScreen {

    private static final int WIDTH = 380;
    private static final int ROW = 26;

    private record Entry(ScreenPlayer player, double distance) {
    }

    private List<Entry> entries = List.of();
    private int left;
    private int top;
    private int visibleRows;
    private int scroll;

    public ScreensScreen() {
        super(Component.translatable("collins.ui.screens"));
    }

    @Override
    protected void layout() {
        entries = collect();
        visibleRows = Math.max(1, Math.min(entries.size(), (height - 90) / ROW));
        left = (width - WIDTH) / 2;
        top = Math.max(8, (height - (visibleRows * ROW + 70)) / 2);
        scroll = Math.clamp(scroll, 0, Math.max(0, entries.size() - visibleRows));
        for (int i = 0; i < visibleRows && scroll + i < entries.size(); i++) {
            add(new Row(entries.get(scroll + i))).at(left + 8, top + 34 + i * ROW, WIDTH - 16, ROW - 2);
        }
        add(new Button(I18n.get("collins.ui.settings"), Button.Style.GHOST, () -> GuiAccess.setScreen(new SettingsScreen(this))))
                .at(left + 8, top + 38 + visibleRows * ROW, 80, Theme.CONTROL);
        add(new Button(I18n.get("gui.done"), Button.Style.PRIMARY, this::onClose))
                .at(left + WIDTH - 88, top + 38 + visibleRows * ROW, 80, Theme.CONTROL);
    }

    private static List<Entry> collect() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            return List.of();
        }
        String dimension = McCompat.dimensionId(minecraft.level);
        Vec3 eye = minecraft.player.getEyePosition(1f);
        return CollinsClient.get().flatMap(CollinsClient::playback).map(playback -> playback.players().stream()
                .filter(p -> p.screen().dimension().equals(dimension))
                .map(p -> {
                    double[] at = p.geometry().closestPoint(eye.x, eye.y, eye.z);
                    return new Entry(p, Math.sqrt(eye.distanceToSqr(at[0], at[1], at[2])));
                })
                .sorted(Comparator.comparingDouble(Entry::distance))
                .toList()).orElse(List.of());
    }

    @Override
    protected void drawBackdrop(UiCanvas canvas) {
        canvas.fill(0, 0, width, height, 0xA0050608);
    }

    @Override
    protected void drawPanels(UiCanvas canvas, int mouseX, int mouseY) {
        int bottom = top + 38 + visibleRows * ROW + Theme.CONTROL + 10;
        Theme.box(canvas, left, top, left + WIDTH, bottom, Theme.GRAPHITE);
        canvas.text(font, I18n.get("collins.ui.screens"), left + 12, top + 12, Theme.TEXT);
        String count = I18n.get("collins.ui.screens_count", entries.size());
        canvas.text(font, count, left + WIDTH - 12 - font.width(count), top + 12, Theme.MUTED);
        canvas.fill(left + 12, top + 26, left + WIDTH - 12, top + 27, Theme.LINE);
        if (entries.isEmpty()) {
            String none = I18n.get("collins.ui.screens_none");
            canvas.text(font, none, left + (WIDTH - font.width(none)) / 2, top + 42, Theme.MUTED);
        } else if (entries.size() > visibleRows) {
            int trackTop = top + 34;
            int trackHeight = visibleRows * ROW - 2;
            int thumb = Math.max(10, trackHeight * visibleRows / entries.size());
            int thumbTop = trackTop + (trackHeight - thumb) * scroll / (entries.size() - visibleRows);
            canvas.fill(left + WIDTH - 5, thumbTop, left + WIDTH - 3, thumbTop + thumb, Theme.LINE);
        }
    }

    @Override
    protected boolean onScroll(double x, double y, double amount) {
        int next = Math.clamp(scroll - (int) Math.signum(amount), 0, Math.max(0, entries.size() - visibleRows));
        if (next != scroll) {
            scroll = next;
            rebuildWidgets();
        }
        return true;
    }

    /** One screen: name and source on the left, distance and state on the right. */
    private final class Row extends Widget {
        private final Entry entry;

        Row(Entry entry) {
            this.entry = entry;
        }

        @Override
        public void draw(UiCanvas canvas, Font font, int mouseX, int mouseY, boolean focused) {
            boolean hover = contains(mouseX, mouseY);
            Theme.box(canvas, x, y, x + width, y + height, hover ? Theme.RAISED_HOVER : Theme.RAISED);
            ScreenState screen = entry.player().screen();
            canvas.text(font, font.plainSubstrByWidth(screen.name(), width / 2), x + 8, y + 4, Theme.TEXT);
            canvas.text(font, font.plainSubstrByWidth(source(screen), width - 120), x + 8, y + 14, Theme.FAINT);
            String distance = I18n.get("collins.ui.blocks", Math.round(entry.distance()));
            canvas.text(font, distance, x + width - 8 - font.width(distance), y + 4, Theme.MUTED);
            String state = I18n.get("collins.ui.status." + stateKey());
            int stateX = x + width - 8 - font.width(state);
            canvas.text(font, state, stateX, y + 14, Theme.MUTED);
            canvas.fill(stateX - 6, y + 16, stateX - 2, y + 20, stateColor());
        }

        private String source(ScreenState screen) {
            if (!screen.media().isPresent()) {
                return "—";
            }
            String host = URI.create(screen.media().url()).getHost();
            return host == null ? screen.media().url() : host.replaceFirst("^www\\.", "");
        }

        private String stateKey() {
            ScreenPlayer player = entry.player();
            if (!player.screen().media().isPresent()) {
                return "idle";
            }
            if (player.phase() == ScreenPlayer.Phase.FAILED) {
                return "failed";
            }
            return player.screen().timeline().paused() ? "paused" : "playing";
        }

        private int stateColor() {
            return switch (stateKey()) {
                case "failed" -> Theme.DANGER;
                case "playing" -> Theme.GOOD;
                default -> Theme.FAINT;
            };
        }

        @Override
        public boolean mouseDown(double mouseX, double mouseY, int button) {
            if (button != 0) {
                return false;
            }
            ScreenState screen = entry.player().screen();
            CollinsClient.get().ifPresent(client -> client.openEditor(screen.id()));
            return true;
        }
    }
}
