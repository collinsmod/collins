package org.sawiq.collins.mc.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Where the open screen and the chat window live (26.1: fields on Minecraft, system lines added explicitly). */
public final class GuiAccess {

    private GuiAccess() {
    }

    /** The screen on top, or {@code null} while playing. */
    public static Screen currentScreen() {
        return Minecraft.getInstance().screen;
    }

    public static void setScreen(Screen screen) {
        Minecraft.getInstance().setScreen(screen);
    }

    /** Adds a client-side line to the chat window. */
    public static void showInChat(Component message) {
        Minecraft.getInstance().gui.getChat().addClientSystemMessage(message);
    }
}
