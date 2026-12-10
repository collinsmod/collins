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
import org.sawiq.collins.mc.ui.kit.Icon;
import org.sawiq.collins.mc.ui.kit.Segmented;
import org.sawiq.collins.mc.ui.kit.Slider;
import org.sawiq.collins.mc.ui.kit.TextField;
import org.sawiq.collins.mc.ui.kit.Toggle;
import org.sawiq.collins.mc.ui.kit.Ui;

/**
 * The player's own Collins settings: a list of rows, label on the left and control on the right. Changes apply
 * at once and are saved when the screen closes.
 */
public final class SettingsScreen extends BoothScreen {

    private static final int[] QUALITY_CAPS = {480, 720, 1080, 1440, 0};
    private static final MediaDescriptor.HardwareDecode[] DECODE = {
            MediaDescriptor.HardwareDecode.AUTO, MediaDescriptor.HardwareDecode.ALWAYS, MediaDescriptor.HardwareDecode.NEVER};

    private static final String[] ROWS = {"enabled", "volume", "active", "distance", "quality", "decode", "invites", "proxy"};

    private final Screen parent;
    private ClientConfig config;
    private TextField proxyField;
    private int left;
    private int top;
    private int boxWidth;
    private int boxHeight;
    private int row;
    private int firstRowY;

    public SettingsScreen(Screen parent) {
        super(Component.translatable("collins.ui.settings"));
        this.parent = parent;
        this.config = CollinsClient.get().map(CollinsClient::config).orElse(ClientConfig.DEFAULTS);
    }

    @Override
    protected void layout() {
        boxWidth = Math.min(windowWidth - px(32), px(620));
        row = Math.min(px(50), (windowHeight - px(170)) / ROWS.length);
        boxHeight = px(78) + ROWS.length * row + px(72);
        left = (windowWidth - boxWidth) / 2;
        top = Math.max(px(12), (windowHeight - boxHeight) / 2);
        surface(left - px(30), top - px(30), boxWidth + px(60), boxHeight + px(60));
        int pad = px(26);
        int controlWidth = Math.min(px(300), boxWidth / 2);
        int controlX = left + boxWidth - pad - controlWidth;
        int control = Math.min(px(36), row - px(10));
        firstRowY = top + px(78);
        int y = firstRowY + (row - control) / 2;
        String on = I18n.get("options.on");
        String off = I18n.get("options.off");

        add(new Toggle(config::enabled, value -> change(config.withEnabled(value)))).at(controlX, y, controlWidth, control);
        y += row;
        add(new Slider(0, 2, 0.05, () -> config.volume(),
                v -> Math.round(v * 100) + "%", v -> change(config.withVolume((float) v)))).at(controlX, y, controlWidth, control);
        y += row;
        add(new Slider(1, 6, 1, () -> config.maxActive(),
                v -> Integer.toString((int) Math.round(v)), v -> change(config.withMaxActive((int) Math.round(v)))))
                .at(controlX, y, controlWidth, control);
        y += row;
        add(new Slider(16, 256, 8, () -> config.maxDistance(),
                v -> I18n.get("collins.ui.blocks", Math.round(v)), v -> change(config.withMaxDistance(v))))
                .at(controlX, y, controlWidth, control);
        y += row;
        add(new Segmented(List.of("480", "720", "1080", "1440", "∞"), this::qualityIndex,
                i -> change(config.withMaxHeight(QUALITY_CAPS[i])))).at(controlX, y, controlWidth, control);
        y += row;
        add(new Segmented(List.of(I18n.get("collins.ui.decode.auto"), on, off), this::decodeIndex,
                i -> change(config.withHardwareDecode(DECODE[i])))).at(controlX, y, controlWidth, control);
        y += row;
        add(new Toggle(config::invites, value -> change(config.withInvites(value)))).at(controlX, y, controlWidth, control);
        y += row;
        proxyField = add(new TextField("socks5://127.0.0.1:1080", 256, proxy -> change(config.withProxy(proxy))));
        proxyField.at(controlX, y, controlWidth, control);
        proxyField.setText(config.proxy());

        int buttonHeight = px(40);
        add(new Button(() -> I18n.get("gui.done"), () -> null, Button.Style.PRIMARY, this::onClose))
                .at(left + boxWidth - pad - px(130), top + boxHeight - pad - buttonHeight, px(130), buttonHeight);
        add(Button.icon(Icon.CLOSE, Button.Style.GHOST, this::onClose))
                .at(left + boxWidth - px(18) - px(36), top + px(18), px(36), px(36));
    }

    @Override
    protected void drawUnder(UiCanvas canvas) {
        canvas.fill(0, 0, width, height, 0x99050608);
    }

    @Override
    protected void paint(Ui ui) {
        ui.panel(left, top, boxWidth, boxHeight, px(18));
        int pad = px(26);
        ui.round(left + pad, top + px(22), px(30), px(30), px(9), Ui.ACCENT_SOFT);
        Icon.SETTINGS.paint(ui, left + pad + px(5), top + px(27), px(20), Ui.ACCENT_HOVER);
        ui.text(I18n.get("collins.ui.settings_title"), ui.font(18, true), Ui.TEXT, left + pad + px(42), top + px(24),
                boxWidth - pad * 2 - px(90));
        var label = ui.font(13.5, false);
        int labelRoom = boxWidth - pad * 2 - Math.min(px(300), boxWidth / 2) - px(16);
        for (int i = 0; i < ROWS.length; i++) {
            int y = firstRowY + i * row;
            if (i > 0) {
                ui.round(left + pad, y, boxWidth - pad * 2, Math.max(1, px(1)), 0, Ui.DIVIDER);
            }
            String text = I18n.get("collins.ui.setting." + ROWS[i]);
            ui.text(text, label, Ui.TEXT, left + pad, y + (row - ui.lineHeight(label)) / 2.0, labelRoom);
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
