package org.sawiq.collins.server.share;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.sawiq.collins.domain.access.Actor;
import org.sawiq.collins.domain.access.Permission;
import org.sawiq.collins.domain.media.MediaUrlPolicy;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.protocol.action.ScreenAction;
import org.sawiq.collins.protocol.packet.ResultCode;
import org.sawiq.collins.server.screen.ActionOutcome;
import org.sawiq.collins.server.screen.ScreenService;

/**
 * Requests from players without control rights to show something on a screen, waiting for an approver.
 *
 * <p>Expired requests stay in the map until {@link #expire()} removes them, so the caller of {@code expire}
 * can tell approvers to drop them from their lists.
 *
 * <p>Approving turns the request into an ordinary {@link ScreenAction.SetMedia} performed by the approver, so
 * the approver's own permissions and the screen lock still apply.
 */
public final class ShareService {

    public static final long LIFETIME_MS = 5 * 60 * 1000;
    private static final int MAX_PENDING = 64;

    /** A pending request; {@code expiresAtMs} is in server time. */
    public record ShareRequest(UUID id, UUID requesterId, String requesterName, Screen screen, MediaRef media, long expiresAtMs) {
    }

    /** Result of submitting a request. */
    public record Submission(ResultCode code, String messageKey, Optional<ShareRequest> request) {
    }

    private final ScreenService screens;
    private final LongSupplier clock;
    private final Map<UUID, ShareRequest> pending = new HashMap<>();

    public ShareService(ScreenService screens, LongSupplier clock) {
        this.screens = screens;
        this.clock = clock;
    }

    public synchronized Submission submit(Actor requester, Screen screen, MediaRef media) {
        if (!requester.hasPermission(Permission.SHARE_REQUEST)) {
            return new Submission(ResultCode.FORBIDDEN, "collins.error.forbidden", Optional.empty());
        }
        if (!media.isPresent() || screens.rules().urlPolicy().check(media.url()) instanceof MediaUrlPolicy.Rejected) {
            return new Submission(ResultCode.INVALID, "collins.error.url.malformed", Optional.empty());
        }
        long now = clock.getAsLong();
        boolean alreadyWaiting = pending.values().stream()
                .anyMatch(r -> r.requesterId().equals(requester.id()) && r.expiresAtMs() > now);
        if (alreadyWaiting) {
            return new Submission(ResultCode.RATE_LIMITED, "collins.error.share_pending", Optional.empty());
        }
        if (pending.size() >= MAX_PENDING) {
            return new Submission(ResultCode.RATE_LIMITED, "collins.error.share_busy", Optional.empty());
        }
        ShareRequest request = new ShareRequest(UUID.randomUUID(), requester.id(), requester.name(), screen, media,
                now + LIFETIME_MS);
        pending.put(request.id(), request);
        return new Submission(ResultCode.OK, "", Optional.of(request));
    }

    /** What happened to an answered request. */
    public sealed interface AnswerResult {
    }

    /** The approver lacks {@link Permission#SHARE_APPROVE}. */
    public record Forbidden() implements AnswerResult {
    }

    /** Someone else answered first or the request expired. */
    public record Gone() implements AnswerResult {
    }

    public record Declined(ShareRequest request) implements AnswerResult {
    }

    /** {@code outcome} can still be a failure, for example when the screen is locked against the approver. */
    public record Approved(ShareRequest request, ActionOutcome outcome) implements AnswerResult {
    }

    public AnswerResult answer(Actor approver, UUID shareId, boolean approve) {
        if (!approver.hasPermission(Permission.SHARE_APPROVE)) {
            return new Forbidden();
        }
        ShareRequest request;
        synchronized (this) {
            request = pending.remove(shareId);
        }
        if (request == null || request.expiresAtMs() <= clock.getAsLong()) {
            return new Gone();
        }
        if (!approve) {
            return new Declined(request);
        }
        ActionOutcome outcome = screens.apply(approver, request.screen().id(), ScreenService.ANY_REVISION,
                new ScreenAction.SetMedia(request.media()));
        return new Approved(request, outcome);
    }

    /** Removes expired requests and returns them so approvers' lists can be cleaned up. */
    public synchronized List<ShareRequest> expire() {
        long now = clock.getAsLong();
        List<ShareRequest> expired = new ArrayList<>();
        for (Iterator<ShareRequest> it = pending.values().iterator(); it.hasNext(); ) {
            ShareRequest request = it.next();
            if (request.expiresAtMs() <= now) {
                expired.add(request);
                it.remove();
            }
        }
        return expired;
    }

    public synchronized List<ShareRequest> pending() {
        return List.copyOf(pending.values());
    }
}
