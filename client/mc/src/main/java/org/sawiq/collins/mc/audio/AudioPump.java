package org.sawiq.collins.mc.audio;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.LockSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One background thread that keeps every screen's OpenAL queue filled. */
public final class AudioPump implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger("Collins");
    private static final long PERIOD_NANOS = 5_000_000;

    private final List<ScreenAudio> streams = new CopyOnWriteArrayList<>();
    private final Thread thread;
    private volatile boolean running = true;

    public AudioPump() {
        thread = new Thread(this::run, "Collins-Audio");
        thread.setDaemon(true);
        thread.start();
    }

    public void add(ScreenAudio audio) {
        streams.add(audio);
    }

    public void remove(ScreenAudio audio) {
        streams.remove(audio);
    }

    private void run() {
        while (running) {
            for (ScreenAudio audio : streams) {
                try {
                    audio.pump();
                } catch (RuntimeException e) {
                    LOG.warn("Audio stream failed and was removed", e);
                    streams.remove(audio);
                }
            }
            LockSupport.parkNanos(PERIOD_NANOS);
        }
    }

    @Override
    public void close() {
        running = false;
        LockSupport.unpark(thread);
    }
}
