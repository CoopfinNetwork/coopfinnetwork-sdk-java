package com.coopfinnetwork.sdk;

import com.google.gson.JsonObject;

/** Any failed call: an API error, a network error or a timeout. {@link #getStatus()} is 0 for network errors. */
public class CoopFinNetworkException extends RuntimeException {
    private final int status;
    private final JsonObject body;

    public CoopFinNetworkException(String message, int status, JsonObject body) {
        super(message);
        this.status = status;
        this.body = body;
    }

    /** HTTP status (0 = network error or timeout). */
    public int getStatus() { return status; }

    /** Decoded response body, or null. */
    public JsonObject getBody() { return body; }
}
