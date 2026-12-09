package org.sawiq.collins.client.resolve;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Chooses which tracks to open.
 *
 * <p>The target height is the smallest of: what the screen covers on this player's monitor, the server cap,
 * the player's own cap. Among tracks at or below it, the tallest wins; ties prefer codecs that are cheap to
 * decode here (hardware-supported first, then H.264 over VP9 over AV1 in software), then lower bitrate.
 */
public final class QualityPolicy {

    /** What was picked; {@code audio} is empty when the video carries sound or none exists. */
    public record Choice(ResolvedMedia.VideoTrack video, Optional<ResolvedMedia.AudioTrack> audio) {
    }

    /** Lowest height picked for any screen, unless a cap says otherwise. */
    public static final int MIN_HEIGHT = 720;

    private final Set<String> hardwareCodecs;

    public QualityPolicy(Set<String> hardwareCodecs) {
        this.hardwareCodecs = Set.copyOf(hardwareCodecs);
    }

    /**
     * @param targetHeight     desired height in pixels; 0 means no limit
     * @param preferredLanguage player's language (for example {@code ru}) for multi-language audio
     */
    public Optional<Choice> choose(ResolvedMedia media, int targetHeight, String preferredLanguage) {
        if (media.videos().isEmpty()) {
            return media.audios().isEmpty() ? Optional.empty()
                    : Optional.of(new Choice(null, pickAudio(media.audios(), preferredLanguage)));
        }
        int limit = targetHeight <= 0 ? Integer.MAX_VALUE : targetHeight;
        List<ResolvedMedia.VideoTrack> fitting = media.videos().stream().filter(v -> v.height() == 0 || v.height() <= limit).toList();
        List<ResolvedMedia.VideoTrack> pool = fitting.isEmpty() ? media.videos() : fitting;
        Comparator<ResolvedMedia.VideoTrack> best = Comparator
                .comparingInt((ResolvedMedia.VideoTrack v) -> fitting.isEmpty() ? -v.height() : v.height())
                .thenComparingInt(v -> -codecCost(v.codec()))
                .thenComparingLong(v -> -v.bitrate());
        ResolvedMedia.VideoTrack video = pool.stream().max(best).orElseThrow();
        Optional<ResolvedMedia.AudioTrack> audio = video.hasAudio() ? Optional.empty() : pickAudio(media.audios(), preferredLanguage);
        return Optional.of(new Choice(video, audio));
    }

    private int codecCost(String codec) {
        String family = codec.toLowerCase(Locale.ROOT);
        if (hardwareCodecs.contains(family)) {
            return 0;
        }
        return switch (family) {
            case "h264", "" -> 1;
            case "vp9" -> 2;
            case "hevc" -> 3;
            case "av1" -> 4;
            default -> 5;
        };
    }

    private static Optional<ResolvedMedia.AudioTrack> pickAudio(List<ResolvedMedia.AudioTrack> audios, String language) {
        String wanted = language == null ? "" : language.toLowerCase(Locale.ROOT);
        return audios.stream().max(Comparator
                .comparingInt((ResolvedMedia.AudioTrack a) -> !wanted.isEmpty() && a.language().toLowerCase(Locale.ROOT).startsWith(wanted) ? 2 : 0)
                .thenComparingInt(a -> a.isDefault() ? 1 : 0)
                .thenComparingInt(a -> a.codec().equals("opus") || a.codec().equals("aac") ? 1 : 0)
                .thenComparingLong(ResolvedMedia.AudioTrack::bitrate));
    }

    /**
     * Height worth decoding for a screen that covers {@code screenPixelHeight} pixels on the monitor: rounded
     * up to the next common ladder step, never below {@link #MIN_HEIGHT}, capped by the server and player
     * limits (0 = no cap).
     *
     * <p>The size is measured from where the player stands when the media opens, and players usually walk up
     * to a screen afterwards, so the estimate gets some headroom and a floor. 720p H.264 costs little to decode.
     */
    public static int targetHeight(int screenPixelHeight, int serverCap, int playerCap) {
        int[] ladder = {144, 240, 360, 480, 720, 1080, 1440, 2160};
        int wanted = Math.max(MIN_HEIGHT, screenPixelHeight * 5 / 4);
        int target = ladder[ladder.length - 1];
        for (int step : ladder) {
            if (step >= wanted) {
                target = step;
                break;
            }
        }
        if (serverCap > 0) {
            target = Math.min(target, serverCap);
        }
        if (playerCap > 0) {
            target = Math.min(target, playerCap);
        }
        return target;
    }
}
