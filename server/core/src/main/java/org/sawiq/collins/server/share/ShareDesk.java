package org.sawiq.collins.server.share;

import java.util.List;
import java.util.UUID;
import org.sawiq.collins.domain.access.Actor;

/** Pending share requests and the one way to answer them, so every answer reaches everyone involved. */
public interface ShareDesk {

    /** Oldest first. */
    List<ShareService.ShareRequest> pendingShares();

    ShareService.AnswerResult answerShare(Actor approver, UUID shareId, boolean approve);
}
