package org.sawiq.collins.mc.ui;

import java.util.List;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.client.media.MediaDescriptor;
import org.sawiq.collins.mc.ClientConfig;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.UiCanvas;
import org.sawiq.collins.mc.ui.kit.BoothScreen;
import org.sawiq.collins.mc.ui.kit.Button;
import org.sawiq.collins.mc.ui.kit.Segmented;
import org.sawiq.collins.mc.ui.kit.Slider;
import org.sawiq.collins.mc.ui.kit.TextField;
import org.sawiq.collins.mc.ui.kit.Theme;

/**
 * The player's own Collins settings: a list of rows, label on the left and control on the right. Changes apply
 * at once and are saved when the screen closes.
 */
public final class SettingsScreen extends BoothScreen {

    private static final int WIDTH = 340;
    private static final int ROW = 24;
    private static final int[] QUALITY_CAPS = {480, 720, 1080, 1440, 0};
    private static final MediaDescriptor.HardwareDecode[] DECODE = {
            MediaDescriptor.HardwareDecode.AUTO, MediaDescriptor.HardwareDecode.ALWAYS, MediaDescriptor.HardwareDecode.NEVER};

    private static final String[] ROWS = {"enabled", "volume", "active", "distance", "quality", "decode", "invites", "proxy"};

    private final Screen parent;
    private ClientConfig config;
    private TextField proxyField;
    private int left;
    private int top;

    public SettingsScreen(Screen parent) {
        super(Component.translatable("collins.ui.settings"));
        this.parent = parent;
        this.config = CollinsClient.get().map(CollinsClient::config).orElse(ClientConfig.DEFAULTS);
    }

    @Override
    protected void layout() {
        left = (width - WIDTH) / 2;
        top = Math.max(8, (height - (ROWS.length * ROW + 64)) / 2);
        int controlX = left + WIDTH / 2;
        int controlWidth = WIDTH / 2 - 12;
        int y = top + 34;
        String on = I18n.get("options.on");
        String off = I18n.get("options.off");

        add(new Segmented(List.of(on, off), () -> config.enabled() ? 0 : 1,
                i -> change(config.withEnabled(i == 0)))).at(controlX, y, controlWidth, Theme.CONTROL);
        y += ROW;
        add(new Slider(0, 2, 0.05, () -> config.volume(),
                v -> Math.round(v * 100) + "%", v -> change(config.withVolume((float) v)))).at(controlX, y, controlWidth, Theme.CONTROL);
        y += ROW;
        add(new Slider(1, 6, 1, () -> config.maxActive(),
                v -> Integer.toString((int) Math.round(v)), v -> change(config.withMaxActive((int) Math.round(v)))))
                .at(controlX, y, controlWidth, Theme.CONTROL);
        y += ROW;
        add(new Slider(16, 256, 8, () -> config.maxDistance(),
                v -> I18n.get("collins.ui.blocks", Math.round(v)), v -> change(config.withMaxDistance(v))))
                .at(controlX, y, controlWidth, Theme.CONTROL);
        y += ROW;
        add(new Segmented(List.of("480", "720", "1080", "1440", "∞"), this::qualityIndex,
                i -> change(config.withMaxHeight(QUALITY_CAPS[i])))).at(controlX, y, controlWidth, Theme.CONTROL);
        y += ROW;
        add(new Segmented(List.of(I18n.get("collins.ui.decode.auto"), on, off), this::decodeIndex,
                i -> change(config.withHardwareDecode(DECODE[i])))).at(controlX, y, controlWidth, Theme.CONTROL);
        y += ROW;
        add(new Segmented(List.of(on, off), () -> config.invites() ? 0 : 1,
                i -> change(config.withInvites(i == 0)))).at(controlX, y, controlWidth, Theme.CONTROL);
        y += ROW;
        proxyField = add(new TextField("socks5://127.0.0.1:1080", 256, proxy -> change(config.withProxy(proxy))));
        proxyField.at(controlX, y, controlWidth, Theme.CONTROL);
        proxyField.setText(config.proxy());

        add(new Button(I18n.get("gui.done"), Button.Style.PRIMARY, this::onClose))
                .at(left + WIDTH - 92, top + 34 + ROWS.length * ROW + 4, 80, Theme.CONTROL);
    }

    @Override
    protected void drawBackdrop(UiCanvas canvas) {
        canvas.fill(0, 0, width, height, 0xA0050608);
    }

    @Override
    protected void drawPanels(UiCanvas canvas, int mouseX, int mouseY) {
        int bottom = top + 34 + ROWS.length * ROW + 30;
        Theme.box(canvas, left, top, left + WIDTH, bottom, Theme.GRAPHITE);
        canvas.text(font, I18n.get("collins.ui.settings_title"), left + 12, top + 12, Theme.TEXT);
        canvas.fill(left + 12, top + 26, left + WIDTH - 12, top + 27, Theme.LINE);
        for (int i = 0; i < ROWS.length; i++) {
            int y = top + 34 + i * ROW;
            canvas.text(font, font.plainSubstrByWidth(I18n.get("collins.ui.setting." + ROWS[i]), WIDTH / 2 - 20),
                    left + 12, y + 5, Theme.MUTED);
        }
    }

    private int qualityIndex() {
        for (int i = 0; i < QUALITY_CAPS.length; i++) {
            if (QUALITY_CAPS[i] == config.maxHeight()) {
                return i;
            }
        }
        return QUALITY_CAPS.length - 1;
    }

    private int decodeIndex() {
        return config.hardwareDecode().ordinal();
    }

    private void change(ClientConfig next) {
        config = next;
    }

    @Override
    public void onClose() {
        ClientConfig finalConfig = config.withProxy(proxyField.text());
        CollinsClient.get().ifPresent(client -> {
            if (!finalConfig.equals(client.config())) {
                client.updateConfig(finalConfig);
            }
        });
        GuiAccess.setScreen(parent);
    }
}
