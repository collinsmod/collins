package org.sawiq.collins.domain.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sawiq.collins.domain.media.MediaUrlPolicy.Accepted;
import org.sawiq.collins.domain.media.MediaUrlPolicy.Reason;
import org.sawiq.collins.domain.media.MediaUrlPolicy.Rejected;

class MediaUrlPolicyTest {

    private final MediaUrlPolicy policy = new MediaUrlPolicy(false);

    @ParameterizedTest
    @ValueSource(strings = {
        "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        "https://vkvideo.ru/video-1_2",
        "https://8.8.8.8/stream.m3u8",
        "https://[2001:4860:4860::8888]/a.mp4",
    })
    void acceptsPublicHttpsUrls(String url) {
        assertInstanceOf(Accepted.class, policy.check(url));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "https://localhost/a.mp4",
        "https://127.0.0.1/a.mp4",
        "https://10.0.0.5/a.mp4",
        "https://192.168.1.1/a.mp4",
        "https://172.20.0.1/a.mp4",
        "https://169.254.169.254/latest/meta-data",
        "https://100.64.0.1/a.mp4",
        "https://0177.0.0.1/a.mp4",
        "https://017700000001/a.mp4",
        "https://[::1]/a.mp4",
        "https://[fd00::1]/a.mp4",
        "https://[fe80::1]/a.mp4",
        "https://[::ffff:127.0.0.1]/a.mp4",
        "https://nas.local/a.mp4",
        "https://router/a.mp4",
    })
    void rejectsNonPublicHosts(String url) {
        assertEquals(new Rejected(Reason.HOST_NOT_PUBLIC), policy.check(url));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://0x7f.1/a.mp4", "https:///a.mp4", "https://exa mple.com/a.mp4"})
    void rejectsHostsJavaCannotParse(String url) {
        assertInstanceOf(Rejected.class, policy.check(url));
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:///etc/passwd", "ftp://example.com/a.mp4", "jar:file:/x!/y", "http://example.com/a.mp4"})
    void rejectsOtherSchemes(String url) {
        assertEquals(new Rejected(Reason.SCHEME_NOT_ALLOWED), policy.check(url));
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:///C:/Videos/film.mp4", "file:///home/me/Видео/a%20b.mkv"})
    void personalScreensAcceptLocalFiles(String url) {
        assertEquals(new Accepted(url, ""), new MediaUrlPolicy(false, true).check(url));
    }

    @ParameterizedTest
    @ValueSource(strings = {"file://nas/share/film.mp4", "file:film.mp4", "file:///C:/a.mp4?x=1", "file:///C:/a.mp4#t"})
    void localFilesMustBePlainPathsOnThisComputer(String url) {
        assertEquals(new Rejected(Reason.MALFORMED), new MediaUrlPolicy(false, true).check(url));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://user:pass@example.com/a.mp4"})
    void rejectsEmbeddedCredentials(String url) {
        assertEquals(new Rejected(Reason.CREDENTIALS_NOT_ALLOWED), policy.check(url));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://example.com/a.mp4"})
    void plainHttpCanBeAllowedExplicitly(String url) {
        assertInstanceOf(Accepted.class, new MediaUrlPolicy(true).check(url));
    }
}
