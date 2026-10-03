package org.sawiq.collins.mc.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Where the open screen and the chat window live (26.2+: screens and chat moved under Minecraft.gui). */
public final class GuiAccess {

    private GuiAccess() {
    }

    /** The screen on top, or {@code null} while playing. */
    public static Screen currentScreen() {
        return Minecraft.getInstance().gui.screen();
    }

    public static void setScreen(Screen screen) {
        Minecraft.getInstance().gui.setScreen(screen);
    }

    /** Adds a client-side line to the chat window. */
    public static void showInChat(Component message) {
        Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(message);
    }
}
