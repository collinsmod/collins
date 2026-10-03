package org.sawiq.collins.client.media;

/** Media could not be opened or resolved; the message is safe to show in diagnostics. */
public final class MediaException extends Exception {

    public MediaException(String message) {
        super(message);
    }

    public MediaException(String message, Throwable cause) {
        super(message, cause);
    }
}
