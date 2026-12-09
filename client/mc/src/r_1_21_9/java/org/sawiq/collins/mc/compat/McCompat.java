package org.sawiq.collins.mc.compat;

import com.mojang.authlib.GameProfile;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;

/** Small version-dependent lookups (1.21.9 - 1.21.10). */
public final class McCompat {

    private McCompat() {
    }

    /** Dimension key as the server names it, for example {@code minecraft:overworld}. */
    public static String dimensionId(Level level) {
        return level.dimension().location().toString();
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

    /** A player's name from their game profile. */
    public static String profileName(GameProfile profile) {
        return profile.name();
    }

    private static final KeyMapping.Category KEYS = KeyMapping.Category.register(
            ResourceLocation.fromNamespaceAndPath("collins", "collins"));

    /** A key binding listed under Collins in the controls screen. */
    public static KeyMapping keyMapping(String name, int key) {
        return new KeyMapping(name, key, KEYS);
    }
}
