package org.sawiq.collins.mc.compat;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;

/** Small version-dependent lookups (26.3). */
public final class McCompat {

    private McCompat() {
    }

    /** Dimension key as the server names it, for example {@code minecraft:overworld}. */
    public static String dimensionId(Level level) {
        return level.dimension().identifier().toString();
    }

    /** Player's master × jukebox volume, 0–1. */
    public static float mediaVolume() {
        var options = Minecraft.getInstance().options;
        return options.getSoundSourceVolume(SoundSource.MASTER) * options.getSoundSourceVolume(SoundSource.RECORDS);
    }

    /** A chat button that runs a client command when clicked. */
    public static MutableComponent commandButton(Component label, String command, ChatFormatting color) {
        return label.copy().withStyle(style -> style.withColor(color).withUnderlined(true)
                .withClickEvent(new ClickEvent.RunCommand(command)));
    }

    /** Sends a normal chat line as the player. */
    public static void sendChat(String message) {
        var player = Minecraft.getInstance().player;
        if (player != null) {
            player.connection.sendChat(message);
        }
    }

    /** File-name-safe key of the current server or single-player world, for per-world personal screens. */
    public static String worldKey() {
        Minecraft minecraft = Minecraft.getInstance();
        String raw;
        if (minecraft.getSingleplayerServer() != null) {
            raw = "local-" + minecraft.getSingleplayerServer().getWorldPath(LevelResource.ROOT).normalize().getFileName();
        } else if (minecraft.getCurrentServer() != null) {
            raw = "server-" + minecraft.getCurrentServer().ip;
        } else {
            raw = "unknown";
        }
        return raw.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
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
