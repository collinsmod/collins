package org.sawiq.collins.server.storage;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
import org.sawiq.collins.domain.screen.Screen;

/** Durable storage for screens. Implementations must write atomically: a crash leaves the old or the new data. */
public interface ScreenRepository {

    List<Screen> loadAll() throws IOException;

    void saveAll(Collection<Screen> screens) throws IOException;
}
