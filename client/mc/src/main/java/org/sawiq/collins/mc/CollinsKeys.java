package org.sawiq.collins.mc;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import net.minecraft.client.KeyMapping;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.McCompat;
import org.sawiq.collins.mc.ui.ScreensScreen;

/** Collins key bindings; loaders register {@link #all()} so they show up in the controls screen. */
public final class CollinsKeys {

    private final KeyMapping screens = McCompat.keyMapping("key.collins.screens", InputConstants.KEY_K);

    public List<KeyMapping> all() {
        return List.of(screens);
    }

    /** Client tick, in game only. */
    void tick() {
        while (screens.consumeClick()) {
            if (GuiAccess.currentScreen() == null) {
                GuiAccess.setScreen(new ScreensScreen());
            }
        }
    }
}
