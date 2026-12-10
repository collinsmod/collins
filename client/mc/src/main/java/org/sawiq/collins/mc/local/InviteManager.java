package org.sawiq.collins.mc.local;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.sawiq.collins.client.invite.Invite;
import org.sawiq.collins.client.invite.InviteCodec;
import org.sawiq.collins.client.resolve.LocalFiles;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.media.MediaUrlPolicy;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.mc.compat.GuiAccess;
import org.sawiq.collins.mc.compat.McCompat;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.model.ScreenState;
import org.sawiq.collins.server.screen.ActionOutcome;
import org.sawiq.collins.server.screen.ScreenService;

/**
 * "Watch together" through chat on servers without Collins.
 *
 * <p>An invite is a normal chat line with a token. Receivers with Collins see a prompt; nothing loads until the
 * player clicks "Watch", and links outside well-known platforms carry a warning that the site will see the
 * player's IP. Prompts are rate-limited per sender and capped in number. Client thread only.
 */
public final class InviteManager {

    private static final long SENDER_COOLDOWN_MS = 30_000;
    private static final long PROMPT_LIFETIME_MS = 5 * 60_000;
    private static final int MAX_PROMPTS = 3;
    private static final Set<String> KNOWN_HOSTS = Set.of("youtube.com", "youtu.be", "vk.com", "vkvideo.ru", "rutube.ru",
            "twitch.tv", "kick.com", "vimeo.com");

    /** Everything the manager needs from the client, so it stays testable and loader-independent. */
    public interface Host {
        boolean invitesEnabled();

        /** True when the server runs Collins; then invites are not used at all. */
        boolean serverHasCollins();

        Optional<LocalScreens> localScreens();

        String currentDimension();
    }

    private record Prompt(Invite invite, String sender, long expiresAtMs) {
    }

    private final Host host;
    private final MediaUrlPolicy urlPolicy = new MediaUrlPolicy(false);
    private final Map<Long, Prompt> prompts = new LinkedHashMap<>();
    private final Map<String, Long> lastBySender = new HashMap<>();
    private final Set<Long> sentByMe = new HashSet<>();

    public InviteManager(Host host) {
        this.host = host;
    }

    /** Posts an invitation for a personal screen; returns feedback for the editor. */
    public Component send(ScreenState screen) {
        if (host.serverHasCollins()) {
            return Component.translatable("collins.invite.use_server");
        }
        if (!screen.media().isPresent()) {
            return Component.translatable("collins.error.no_media");
        }
        if (LocalFiles.isFileUrl(screen.media().url())) {
            return Component.translatable("collins.invite.local_file");
        }
        long now = System.currentTimeMillis();
        Invite invite = new Invite(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), screen.media().url(),
                screen.dimension(), screen.bounds(), screen.timeline().positionAt(now), screen.timeline().paused(), now / 1000);
        Optional<String> token = InviteCodec.encode(invite);
        if (token.isEmpty()) {
            return Component.translatable("collins.invite.too_long");
        }
        if (sentByMe.size() >= 64) {
            sentByMe.clear();
        }
        sentByMe.add(invite.inviteId());
        McCompat.sendChat("[Collins] " + token.get());
        return Component.translatable("collins.invite.sent");
    }

    /**
     * Inspects every incoming chat line.
     *
     * @param signedSender the sender reported by the chat signature, or {@code null} for system lines
     * @return true when the line was an invitation shown as a prompt, so the raw token line can be hidden
     */
    public boolean onChat(String signedSender, String line) {
        if (!host.invitesEnabled() || host.serverHasCollins()) {
            return false;
        }
        Optional<Invite> parsed = InviteCodec.find(line);
        if (parsed.isEmpty() || sentByMe.contains(parsed.get().inviteId())) {
            return false;
        }
        Invite invite = parsed.get();
        if (!(urlPolicy.check(invite.url()) instanceof MediaUrlPolicy.Accepted accepted)) {
            return false;
        }
        String sender = signedSender != null ? signedSender : senderOf(line);
        long now = System.currentTimeMillis();
        expire(now);
        Long last = lastBySender.get(sender);
        if ((last != null && now - last < SENDER_COOLDOWN_MS) || prompts.containsKey(invite.inviteId())) {
            return false;
        }
        lastBySender.put(sender, now);
        if (prompts.size() >= MAX_PROMPTS) {
            prompts.remove(prompts.keySet().iterator().next());
        }
        prompts.put(invite.inviteId(), new Prompt(invite, sender, now + PROMPT_LIFETIME_MS));
        showPrompt(invite, sender, accepted.host());
        return true;
    }

    private void showPrompt(Invite invite, String sender, String mediaHost) {
        Component watch = McCompat.commandButton(Component.translatable("collins.invite.watch"),
                "/collinsc invite accept " + invite.inviteId(), ChatFormatting.GREEN);
        Component ignore = McCompat.commandButton(Component.translatable("collins.invite.ignore"),
                "/collinsc invite ignore " + invite.inviteId(), ChatFormatting.GRAY);
        Component who = sender.isEmpty() ? Component.translatable("collins.invite.someone") : Component.literal(sender);
        Component line = Component.translatable("collins.invite.prompt", who, mediaHost).copy()
                .append(" ").append(watch).append(" ").append(ignore);
        GuiAccess.showInChat(line);
        if (!isKnownHost(mediaHost)) {
            GuiAccess.showInChat(Component.translatable("collins.invite.ip_warning", mediaHost).copy().withStyle(ChatFormatting.GOLD));
        }
    }

    /** Creates or reuses a personal screen at the invited spot and starts it at the inviter's position. */
    public Component accept(long inviteId) {
        Prompt prompt = prompts.remove(inviteId);
        if (prompt == null || prompt.expiresAtMs() < System.currentTimeMillis()) {
            return Component.translatable("collins.invite.expired");
        }
        Optional<LocalScreens> local = host.localScreens();
        if (local.isEmpty()) {
            return Component.translatable("collins.invite.unavailable");
        }
        LocalScreens screens = local.get();
        Invite invite = prompt.invite();
        Screen screen = screens.all().stream()
                .filter(s -> s.dimension().equals(invite.dimension()) && s.bounds().equals(invite.bounds()))
                .findFirst()
                .orElse(null);
        if (screen == null) {
            String name = uniqueName(screens, prompt.sender().isEmpty() ? "invite" : "invite-" + prompt.sender());
            ActionOutcome created = screens.create(name, invite.dimension(), invite.bounds());
            if (!created.isSuccess()) {
                return Component.translatable(created.messageKey());
            }
            screen = created.screen().orElseThrow();
        }
        var id = screen.id();
        screens.apply(id, ScreenService.ANY_REVISION, new ScreenAction.SetMedia(MediaRef.of(invite.url())));
        screens.apply(id, ScreenService.ANY_REVISION, new ScreenAction.Seek(invite.positionAt(System.currentTimeMillis())));
        if (invite.paused()) {
            screens.apply(id, ScreenService.ANY_REVISION, new ScreenAction.Pause());
        }
        return prompt.sender().isEmpty() ? Component.translatable("collins.invite.accepted_anonymous")
                : Component.translatable("collins.invite.accepted", prompt.sender());
    }

    public Component ignore(long inviteId) {
        prompts.remove(inviteId);
        return Component.translatable("collins.invite.ignored");
    }

    private void expire(long now) {
        for (Iterator<Prompt> it = prompts.values().iterator(); it.hasNext(); ) {
            if (it.next().expiresAtMs() < now) {
                it.remove();
            }
        }
        lastBySender.values().removeIf(time -> now - time > SENDER_COOLDOWN_MS);
    }

    private static String uniqueName(LocalScreens screens, String base) {
        String clean = base.replaceAll("[^\\p{L}\\p{N}_-]", "");
        String name = clean.length() > Screen.MAX_NAME_LENGTH - 3 ? clean.substring(0, Screen.MAX_NAME_LENGTH - 3) : clean;
        String candidate = name.isEmpty() ? "invite" : name;
        for (int n = 2; screens.findByName(candidate).isPresent(); n++) {
            candidate = name + "-" + n;
        }
        return candidate;
    }

    /** Best effort: vanilla chat lines start with {@code <name>}; anything else is one anonymous sender, "". */
    private static String senderOf(String line) {
        if (line.startsWith("<")) {
            int end = line.indexOf('>');
            if (end > 1 && end < 40) {
                return line.substring(1, end);
            }
        }
        return "";
    }

    private static boolean isKnownHost(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        for (String known : KNOWN_HOSTS) {
            if (lower.equals(known) || lower.endsWith("." + known)) {
                return true;
            }
        }
        return false;
    }
}
