package org.sawiq.collins.mc.ui;

import java.awt.Font;
import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.client.resolve.LocalFiles;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.UiCanvas;
import org.sawiq.collins.mc.ui.kit.BoothScreen;
import org.sawiq.collins.mc.ui.kit.Button;
import org.sawiq.collins.mc.ui.kit.Icon;
import org.sawiq.collins.mc.ui.kit.Ui;
import org.sawiq.collins.mc.ui.kit.UiKey;
import org.sawiq.collins.mc.ui.kit.Widget;

/**
 * Picks a video from this computer for a personal screen.
 *
 * <p>Drawn with the same kit as the other screens instead of a system dialog: the dialog library Minecraft used
 * to ship is gone from 26.3 on, and this looks and behaves the same on every version and system. Only folders
 * and media files are listed; hidden entries are skipped.
 */
public final class FilePickerScreen extends BoothScreen {

    private static final int MAX_ENTRIES = 2_000;
    private static final Comparator<Path> BY_NAME =
            Comparator.comparing(path -> path.getFileName() == null ? path.toString() : path.getFileName().toString(),
                    String.CASE_INSENSITIVE_ORDER);
    /** Where the last file was picked, so the next pick starts there. Kept for the game session only. */
    private static Path lastDirectory;

    private record Place(String key, Path path) {
    }

    private final Screen parent;
    private final Consumer<Path> onPick;
    /** Null while the list of drives is shown. */
    private Path directory;
    private List<Path> entries = List.of();
    private String problem = "";
    private int left;
    private int top;
    private int boxWidth;
    private int boxHeight;
    private int rowHeight;
    private int listTop;
    private int visibleRows;
    private int scroll;

    public FilePickerScreen(Screen parent, Consumer<Path> onPick) {
        super(Component.translatable("collins.files.title"));
        this.parent = parent;
        this.onPick = onPick;
        Path start = lastDirectory != null && Files.isDirectory(lastDirectory) ? lastDirectory : defaultDirectory();
        load(start);
    }

    private static Path defaultDirectory() {
        Path home = Path.of(System.getProperty("user.home"));
        Path videos = home.resolve("Videos");
        return Files.isDirectory(videos) ? videos : home;
    }

    private static List<Place> places() {
        Path home = Path.of(System.getProperty("user.home"));
        List<Place> places = new ArrayList<>();
        for (String[] place : new String[][] {{"videos", "Videos"}, {"downloads", "Downloads"}, {"desktop", "Desktop"}}) {
            Path path = home.resolve(place[1]);
            if (Files.isDirectory(path)) {
                places.add(new Place("collins.files.place." + place[0], path));
            }
        }
        places.add(new Place("collins.files.place.home", home));
        places.add(new Place("collins.files.place.drives", null));
        return places;
    }

    /** Shows {@code target}, or the drives for {@code null}; an unreadable folder keeps the current list. */
    private void load(Path target) {
        try {
            entries = target == null ? drives() : list(target);
            directory = target;
            problem = "";
            scroll = 0;
        } catch (IOException | SecurityException e) {
            problem = I18n.get("collins.files.unreadable");
        }
    }

    private static List<Path> drives() {
        List<Path> drives = new ArrayList<>();
        for (File root : File.listRoots()) {
            drives.add(root.toPath());
        }
        return drives;
    }

    private static List<Path> list(Path folder) throws IOException {
        List<Path> folders = new ArrayList<>();
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder)) {
            for (Path entry : stream) {
                if (isHidden(entry)) {
                    continue;
                }
                if (Files.isDirectory(entry)) {
                    folders.add(entry);
                } else if (LocalFiles.isMedia(entry)) {
                    files.add(entry);
                }
                if (folders.size() + files.size() >= MAX_ENTRIES) {
                    break;
                }
            }
        }
        folders.sort(BY_NAME);
        files.sort(BY_NAME);
        folders.addAll(files);
        return folders;
    }

    private static boolean isHidden(Path entry) {
        String name = entry.getFileName().toString();
        if (name.startsWith(".") || name.startsWith("$")) {
            return true;
        }
        try {
            return Files.isHidden(entry);
        } catch (IOException e) {
            return true;
        }
    }

    private void open(Path target) {
        load(target);
        rebuildWidgets();
    }

    private void goUp() {
        if (directory != null) {
            open(directory.getParent());
        }
    }

    private void pick(Path file) {
        lastDirectory = file.getParent();
        GuiAccess.setScreen(parent);
        onPick.accept(file);
    }

    @Override
    public void onClose() {
        GuiAccess.setScreen(parent);
    }

    @Override
    protected void layout() {
        boxWidth = Math.min(windowWidth - px(32), px(680));
        rowHeight = px(46);
        int room = windowHeight - px(260);
        visibleRows = Math.max(3, Math.min(10, room / rowHeight));
        boxHeight = px(150) + visibleRows * rowHeight + px(70);
        left = (windowWidth - boxWidth) / 2;
        top = Math.max(px(12), (windowHeight - boxHeight) / 2);
        listTop = top + px(150);
        surface(left - px(30), top - px(30), boxWidth + px(60), boxHeight + px(60));
        int pad = px(22);

        add(Button.icon(Icon.CLOSE, Button.Style.GHOST, this::onClose))
                .at(left + boxWidth - px(18) - px(36), top + px(18), px(36), px(36));
        Button up = add(Button.icon(Icon.UP, Button.Style.SECONDARY, this::goUp));
        up.at(left + pad, top + px(66), px(34), px(34));
        up.setEnabled(directory != null);

        int x = left + pad;
        int placeY = top + px(108);
        for (Place place : places()) {
            String label = I18n.get(place.key());
            int width = px(26) + label.length() * px(7.5);
            if (x + width > left + boxWidth - pad) {
                break;
            }
            Button button = add(new Button(() -> label, () -> null, Button.Style.GHOST, () -> open(place.path())));
            button.selectedWhen(() -> place.path() == null ? directory == null : place.path().equals(directory))
                    .at(x, placeY, width, px(30));
            x += width + px(6);
        }

        scroll = Math.clamp(scroll, 0, Math.max(0, entries.size() - visibleRows));
        for (int i = 0; i < visibleRows && scroll + i < entries.size(); i++) {
            add(new Row(entries.get(scroll + i))).at(left + pad, listTop + i * rowHeight, boxWidth - pad * 2 - px(8), rowHeight - px(4));
        }
        add(new Button(() -> I18n.get("gui.cancel"), () -> null, Button.Style.SECONDARY, this::onClose))
                .at(left + boxWidth - pad - px(130), top + boxHeight - pad - px(38), px(130), px(38));
    }

    @Override
    protected void drawUnder(UiCanvas canvas) {
        canvas.fill(0, 0, width, height, 0x99050608);
    }

    @Override
    protected void paint(Ui ui) {
        ui.panel(left, top, boxWidth, boxHeight, px(18));
        int pad = px(22);
        ui.round(left + pad, top + px(22), px(30), px(30), px(9), Ui.ACCENT_SOFT);
        Icon.FOLDER.paint(ui, left + pad + px(5), top + px(27), px(20), Ui.ACCENT_TEXT);
        ui.text(I18n.get("collins.files.title"), ui.font(18, true), Ui.TEXT, left + pad + px(42), top + px(24), boxWidth / 2);

        Font pathFont = ui.font(13, false);
        int pathLeft = left + pad + px(46);
        int pathRoom = left + boxWidth - pad - pathLeft;
        String where = directory == null ? I18n.get("collins.files.place.drives") : directory.toString();
        ui.middle(tail(ui, pathFont, where, pathRoom), pathFont, Ui.MUTED, pathLeft, top + px(66), px(34), pathRoom);

        Font note = ui.font(12.5, false);
        int footerY = top + boxHeight - pad - px(38);
        String footer = problem.isEmpty() ? I18n.get("collins.files.private") : problem;
        ui.middle(footer, note, problem.isEmpty() ? Ui.FAINT : Ui.DANGER, left + pad, footerY, px(38), boxWidth - pad * 2 - px(150));

        if (entries.isEmpty()) {
            ui.centered(I18n.get("collins.files.empty"), ui.font(14, false), Ui.MUTED, left + pad, listTop,
                    boxWidth - pad * 2, rowHeight * 2);
        } else if (entries.size() > visibleRows) {
            int trackHeight = visibleRows * rowHeight - px(4);
            int thumb = Math.max(px(24), trackHeight * visibleRows / entries.size());
            int thumbTop = listTop + (trackHeight - thumb) * scroll / (entries.size() - visibleRows);
            int barX = left + boxWidth - pad;
            ui.round(barX, listTop, px(4), trackHeight, px(2), Ui.SURFACE);
            ui.round(barX, thumbTop, px(4), thumb, px(2), Ui.SURFACE_PRESSED);
        }
    }

    /** The end of a long path, which says more than its start. */
    private static String tail(Ui ui, Font font, String text, int room) {
        if (ui.textWidth(font, text) <= room) {
            return text;
        }
        for (int start = 1; start < text.length(); start++) {
            String cut = "…" + text.substring(start);
            if (ui.textWidth(font, cut) <= room) {
                return cut;
            }
        }
        return "…";
    }

    @Override
    protected boolean onScroll(double x, double y, double amount) {
        int next = Math.clamp(scroll - (int) Math.signum(amount) * 3L, 0, Math.max(0, entries.size() - visibleRows));
        if (next != scroll) {
            scroll = next;
            rebuildWidgets();
        }
        return true;
    }

    @Override
    protected boolean onScreenKey(UiKey key, boolean shift) {
        if (key == UiKey.BACKSPACE) {
            goUp();
            return true;
        }
        return false;
    }

    private static String size(Path file) {
        try {
            double megabytes = Files.size(file) / (1024.0 * 1024.0);
            return megabytes >= 1024
                    ? I18n.get("collins.files.gb", String.format(Locale.ROOT, "%.1f", megabytes / 1024))
                    : I18n.get("collins.files.mb", Math.max(1, Math.round(megabytes)));
        } catch (IOException e) {
            return "";
        }
    }

    /** A folder opens on click, a file is picked. */
    private final class Row extends Widget {
        private final Path path;
        private final boolean folder;
        private final String detail;

        Row(Path path) {
            this.path = path;
            this.folder = directory == null || Files.isDirectory(path);
            this.detail = folder ? "" : size(path);
        }

        @Override
        public void paint(Ui ui, boolean hovered, boolean focused) {
            ui.round(x, y, width, height, ui.px(10), hovered ? Ui.SURFACE_HOVER : Ui.SURFACE);
            int iconSize = ui.px(20);
            (folder ? Icon.FOLDER : Icon.FILM).paint(ui, x + ui.px(12), y + (height - iconSize) / 2.0, iconSize,
                    folder ? Ui.MUTED : Ui.ACCENT_TEXT);
            Font name = ui.font(14, !folder);
            Font small = ui.font(12.5, false);
            int detailWidth = detail.isEmpty() ? 0 : ui.textWidth(small, detail) + ui.px(12);
            int textLeft = x + ui.px(44);
            String label = path.getFileName() == null ? path.toString() : path.getFileName().toString();
            ui.middle(label, name, Ui.TEXT, textLeft, y, height, x + width - ui.px(14) - detailWidth - textLeft);
            if (!detail.isEmpty()) {
                ui.middle(detail, small, Ui.MUTED, x + width - ui.px(14) - ui.textWidth(small, detail), y, height, detailWidth);
            }
        }

        @Override
        public boolean mouseDown(double mouseX, double mouseY, int button) {
            if (button != 0) {
                return false;
            }
            if (folder) {
                open(path);
            } else {
                pick(path);
            }
            return true;
        }
    }
}
