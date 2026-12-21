package com.coopfinnetwork.sdk;

import com.google.gson.JsonObject;

/** The API key or secret key was refused, or the token could not be renewed. */
public class AuthenticationException extends CoopFinNetworkException {
    public AuthenticationException(String message, int status, JsonObject body) { super(message, status, body); }
}
