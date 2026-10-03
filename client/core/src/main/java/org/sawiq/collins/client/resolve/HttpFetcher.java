package org.sawiq.collins.client.resolve;

import java.util.Map;

/** Blocking HTTP for resolvers. In the game it is backed by the native network layer (proxy, address policy). */
public interface HttpFetcher {

    /** @param body null for GET */
    record Request(String method, String url, Map<String, String> headers, String body) {
        public Request {
            headers = Map.copyOf(headers);
        }

        public static Request get(String url, Map<String, String> headers) {
            return new Request("GET", url, headers, null);
        }

        public static Request post(String url, Map<String, String> headers, String body) {
            return new Request("POST", url, headers, body);
        }
    }

    record Response(int status, String finalUrl, String body) {
        public boolean isSuccess() {
            return status >= 200 && status < 300;
        }
    }

    Response fetch(Request request) throws java.io.IOException;
}
