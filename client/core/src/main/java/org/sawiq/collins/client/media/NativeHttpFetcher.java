package org.sawiq.collins.client.media;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.lwjgl.system.MemoryUtil;
import org.sawiq.collins.client.resolve.HttpFetcher;

/**
 * Resolver HTTP through the native network layer, so API calls share the player's proxy, the public-address
 * policy and the TLS stack with the media streams themselves.
 */
public final class NativeHttpFetcher implements HttpFetcher {

    private static final int ERROR_CAPACITY = 512;
    private static final int URL_CAPACITY = 4096;

    private final MediaDescriptor.NetworkSettings network;

    public NativeHttpFetcher(MediaDescriptor.NetworkSettings network) {
        this.network = network;
    }

    @Override
    public Response fetch(Request request) throws IOException {
        if (!NativeLibrary.status().loaded()) {
            throw new IOException("Native network layer unavailable");
        }
        JsonObject json = new JsonObject();
        json.addProperty("method", request.method());
        json.addProperty("url", request.url());
        JsonObject headers = new JsonObject();
        request.headers().forEach(headers::addProperty);
        json.add("headers", headers);
        if (request.body() != null) {
            json.addProperty("body", request.body());
        }
        JsonObject net = new JsonObject();
        net.addProperty("proxy", network.proxy());
        net.addProperty("allowPlainHttp", network.allowPlainHttp());
        net.addProperty("allowPrivate", network.allowPrivate());
        json.add("net", net);

        ByteBuffer encoded = MemoryUtil.memUTF8(json.toString(), false);
        long error = MemoryUtil.nmemCalloc(1, ERROR_CAPACITY);
        long handle = 0;
        try {
            handle = NativeMedia.httpFetch(MemoryUtil.memAddress(encoded), encoded.remaining(), error, ERROR_CAPACITY);
            if (handle == 0) {
                throw new IOException(MemoryUtil.memUTF8Safe(error));
            }
            int status = NativeMedia.httpStatus(handle);
            int length = Math.max(0, NativeMedia.httpBodyLength(handle));
            Charset charset = charsetOf(copy(handle, 256, Part.CONTENT_TYPE));
            String body = copy(handle, length, Part.BODY, charset);
            String finalUrl = copy(handle, URL_CAPACITY, Part.FINAL_URL);
            return new Response(status, finalUrl, body);
        } finally {
            if (handle != 0) {
                NativeMedia.httpFree(handle);
            }
            MemoryUtil.memFree(encoded);
            MemoryUtil.nmemFree(error);
        }
    }

    private enum Part {
        BODY, FINAL_URL, CONTENT_TYPE
    }

    private static String copy(long handle, int capacity, Part part) {
        return copy(handle, capacity, part, StandardCharsets.UTF_8);
    }

    private static String copy(long handle, int capacity, Part part, Charset charset) {
        if (capacity == 0) {
            return "";
        }
        long buffer = MemoryUtil.nmemAlloc(capacity);
        try {
            int copied = switch (part) {
                case BODY -> NativeMedia.httpBodyCopy(handle, buffer, capacity);
                case FINAL_URL -> NativeMedia.httpFinalUrl(handle, buffer, capacity);
                case CONTENT_TYPE -> NativeMedia.httpContentType(handle, buffer, capacity);
            };
            if (copied <= 0) {
                return "";
            }
            byte[] bytes = new byte[copied];
            MemoryUtil.memByteBuffer(buffer, copied).get(bytes);
            return new String(bytes, charset);
        } finally {
            MemoryUtil.nmemFree(buffer);
        }
    }

    /** VK still answers some calls in windows-1251; everything else is UTF-8. */
    static Charset charsetOf(String contentType) {
        for (String part : contentType.split(";")) {
            String trimmed = part.strip();
            if (trimmed.regionMatches(true, 0, "charset=", 0, 8)) {
                try {
                    return Charset.forName(trimmed.substring(8).replace("\"", "").strip());
                } catch (IllegalArgumentException e) {
                    return StandardCharsets.UTF_8;
                }
            }
        }
        return StandardCharsets.UTF_8;
    }
}
