package org.sawiq.collins.server.platform;

/** Logging sink supplied by each server platform, so the core does not pick a logging framework. */
public interface ServerLog {

    void info(String message);

    void warn(String message);

    void error(String message, Throwable cause);
}
