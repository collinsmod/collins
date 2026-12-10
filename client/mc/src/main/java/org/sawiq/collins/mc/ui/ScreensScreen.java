package org.sawiq.collins.mc.ui;

import java.awt.Color;
import java.awt.Font;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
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
import org.sawiq.collins.mc.ui.kit.Icon;
import org.sawiq.collins.mc.ui.kit.Ui;
import org.sawiq.collins.mc.ui.kit.Widget;
import org.sawiq.collins.protocol.model.ScreenState;

/**
 * Every screen in the player's dimension, nearest first. A row opens that screen's editor; the server decides
 * whether it is close enough, except for admins, who may control any screen from here.
 */
public final class ScreensScreen extends BoothScreen {

    private record Entry(ScreenPlayer player, double distance) {
    }

    private List<Entry> entries = List.of();
    private int left;
    private int top;
    private int boxWidth;
    private int boxHeight;
    private int rowHeight;
    private int listTop;
    private int visibleRows;
    private int scroll;

    public ScreensScreen() {
        super(Component.translatable("collins.ui.screens"));
    }

    @Override
    protected void layout() {
        entries = collect();
        boxWidth = Math.min(windowWidth - px(32), px(640));
        rowHeight = px(64);
        int room = windowHeight - px(200);
        visibleRows = Math.max(1, Math.min(Math.max(1, entries.size()), room / rowHeight));
        boxHeight = px(80) + visibleRows * rowHeight + px(72);
        left = (windowWidth - boxWidth) / 2;
        top = Math.max(px(12), (windowHeight - boxHeight) / 2);
        listTop = top + px(76);
        surface(left - px(30), top - px(30), boxWidth + px(60), boxHeight + px(60));
        scroll = Math.clamp(scroll, 0, Math.max(0, entries.size() - visibleRows));
        int pad = px(18);
        for (int i = 0; i < visibleRows && scroll + i < entries.size(); i++) {
            add(new Row(entries.get(scroll + i))).at(left + pad, listTop + i * rowHeight, boxWidth - pad * 2 - px(8), rowHeight - px(6));
        }
        int buttonY = top + boxHeight - px(22) - px(40);
        add(new Button(() -> I18n.get("collins.ui.settings"), () -> Icon.SETTINGS, Button.Style.SECONDARY,
                () -> GuiAccess.setScreen(new SettingsScreen(this))))
                .at(left + px(22), buttonY, px(150), px(40));
        add(new Button(() -> I18n.get("gui.done"), () -> null, Button.Style.PRIMARY, this::onClose))
                .at(left + boxWidth - px(22) - px(130), buttonY, px(130), px(40));
        add(Button.icon(Icon.CLOSE, Button.Style.GHOST, this::onClose))
                .at(left + boxWidth - px(18) - px(36), top + px(18), px(36), px(36));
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
    protected void drawUnder(UiCanvas canvas) {
        canvas.fill(0, 0, width, height, 0x99050608);
    }

    @Override
    protected long repaintIntervalMs() {
        return 500;
    }

    @Override
    protected void paint(Ui ui) {
        ui.panel(left, top, boxWidth, boxHeight, px(18));
        int pad = px(22);
        ui.round(left + pad, top + px(22), px(30), px(30), px(9), Ui.ACCENT_SOFT);
        Icon.LIST.paint(ui, left + pad + px(5), top + px(27), px(20), Ui.ACCENT_HOVER);
        Font title = ui.font(18, true);
        String heading = I18n.get("collins.ui.screens");
        ui.text(heading, title, Ui.TEXT, left + pad + px(42), top + px(24), boxWidth / 2);
        String count = I18n.get("collins.ui.screens_count", entries.size());
        ui.text(count, ui.font(13, false), Ui.MUTED, left + pad + px(52) + ui.textWidth(title, heading), top + px(28), boxWidth / 3);
        if (entries.isEmpty()) {
            Font font = ui.font(14, false);
            ui.centered(I18n.get("collins.ui.screens_none"), font, Ui.MUTED, left + pad, listTop, boxWidth - pad * 2, rowHeight);
        } else if (entries.size() > visibleRows) {
            int trackHeight = visibleRows * rowHeight - px(6);
            int thumb = Math.max(px(24), trackHeight * visibleRows / entries.size());
            int thumbTop = listTop + (trackHeight - thumb) * scroll / (entries.size() - visibleRows);
            int barX = left + boxWidth - px(18) - px(4);
            ui.round(barX, listTop, px(4), trackHeight, px(2), Ui.SURFACE);
            ui.round(barX, thumbTop, px(4), thumb, px(2), Ui.SURFACE_PRESSED);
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

    /** One screen: name and source on the left, distance and state on the right. The whole row opens the editor. */
    private final class Row extends Widget {
        private final Entry entry;

        Row(Entry entry) {
            this.entry = entry;
        }

        @Override
        public void paint(Ui ui, boolean hovered, boolean focused) {
            ui.round(x, y, width, height, ui.px(12), hovered ? Ui.SURFACE_HOVER : Ui.SURFACE);
            ScreenState screen = entry.player().screen();
            String key = StatusBadge.key(screen, Optional.of(entry.player()));
            Color color = StatusBadge.color(key);
            int box = height - ui.px(20);
            ui.round(x + ui.px(10), y + ui.px(10), box, box, ui.px(9),
                    new Color(color.getRed(), color.getGreen(), color.getBlue(), 40));
            Icon icon = key.equals("playing") ? Icon.PLAY : key.equals("paused") ? Icon.PAUSE : Icon.FIT;
            int iconSize = box * 11 / 20;
            icon.paint(ui, x + ui.px(10) + (box - iconSize) / 2.0, y + ui.px(10) + (box - iconSize) / 2.0, iconSize, color);

            int textLeft = x + ui.px(10) + box + ui.px(14);
            Font name = ui.font(14.5, true);
            Font small = ui.font(12.5, false);
            String distance = I18n.get("collins.ui.blocks", Math.round(entry.distance()));
            int distanceWidth = ui.textWidth(small, distance);
            int nameRoom = x + width - ui.px(16) - textLeft - distanceWidth - ui.px(12);
            int lines = ui.lineHeight(name) + ui.lineHeight(small);
            double textTop = y + (height - lines) / 2.0;
            ui.text(screen.name(), name, Ui.TEXT, textLeft, textTop, nameRoom);
            ui.text(source(screen), small, Ui.MUTED, textLeft, textTop + ui.lineHeight(name), nameRoom);
            ui.text(distance, small, Ui.MUTED, x + width - ui.px(16) - distanceWidth, textTop, distanceWidth + 1);
            String state = I18n.get("collins.ui.status." + key);
            int stateWidth = ui.textWidth(small, state);
            ui.text(state, small, color, x + width - ui.px(16) - stateWidth, textTop + ui.lineHeight(name), stateWidth + 1);
        }

        private String source(ScreenState screen) {
            if (!screen.media().isPresent()) {
                return "—";
            }
            try {
                String host = URI.create(screen.media().url()).getHost();
                return host == null ? screen.media().url() : host.replaceFirst("^www\\.", "");
            } catch (IllegalArgumentException notAUri) {
                return screen.media().url();
            }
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
