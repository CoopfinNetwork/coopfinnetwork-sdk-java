package com.coopfinnetwork.sdk;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * CoopFinNetwork SDK for Java (11+). Sandbox by default (no real money).
 *
 * <pre>{@code
 * CoopFinNetwork cfn = CoopFinNetwork.builder(apiKey, secretKey).environment("sandbox").build();
 * JsonObject s = cfn.checkout().createSession(Map.of(
 *     "order_id", "order-1043", "amount", "25.00", "description", "Order #1043",
 *     "success_url", "https://shop.example.com/paid", "error_url", "https://shop.example.com/failed"));
 * }</pre>
 *
 * Parameters and fields keep the API's own names (snake_case), so the API documentation applies as is.
 */
public final class CoopFinNetwork {
    public static final String DEFAULT_BASE_URL = "https://api.coopfinnetwork.com";

    /** Sends a request: returns {status, body bytes, content type}. Replaceable for tests. */
    public interface Transport {
        Response send(String method, String url, Map<String, String> headers, String body, Duration timeout);
    }

    public static final class Response {
        public final int status;
        public final byte[] body;
        public final String contentType;

        public Response(int status, byte[] body, String contentType) {
            this.status = status;
            this.body = body;
            this.contentType = contentType == null ? "" : contentType;
        }
    }

    public static final class Builder {
        private final String apiKey, secretKey;
        private String environment = "sandbox", baseUrl = DEFAULT_BASE_URL;
        private Duration timeout = Duration.ofSeconds(30);
        private Transport transport;

        private Builder(String apiKey, String secretKey) { this.apiKey = apiKey; this.secretKey = secretKey; }

        /** "sandbox" (default) or "live". */
        public Builder environment(String environment) { this.environment = environment; return this; }
        public Builder baseUrl(String baseUrl) { this.baseUrl = baseUrl; return this; }
        public Builder timeout(Duration timeout) { this.timeout = timeout; return this; }
        public Builder transport(Transport transport) { this.transport = transport; return this; }

        public CoopFinNetwork build() { return new CoopFinNetwork(this); }
    }

    public static Builder builder(String apiKey, String secretKey) { return new Builder(apiKey, secretKey); }

    private static final Gson GSON = new Gson();

    private final String environment, base, key, secret;
    private final Duration timeout;
    private final Transport transport;
    private String token;
    private long tokenExpires;

    private final Checkout checkout = new Checkout();
    private final CardPayments cardPayments = new CardPayments();
    private final Cardholders cardholders = new Cardholders();
    private final Cards cards = new Cards();
    private final Esim esim = new Esim();
    private final Airtime airtime = new Airtime();
    private final Wallet wallet = new Wallet();

    private CoopFinNetwork(Builder b) {
        if (b.apiKey == null || b.apiKey.isEmpty() || b.secretKey == null || b.secretKey.isEmpty()) {
            throw new IllegalArgumentException("apiKey and secretKey are required.");
        }
        if (!"sandbox".equals(b.environment) && !"live".equals(b.environment)) {
            throw new IllegalArgumentException("environment must be 'sandbox' or 'live'.");
        }
        this.key = b.apiKey;
        this.secret = b.secretKey;
        this.environment = b.environment;
        this.base = b.baseUrl.replaceAll("/+$", "");
        this.timeout = b.timeout;
        this.transport = b.transport != null ? b.transport : new HttpTransport();
    }

    public String environment() { return environment; }
    public Checkout checkout() { return checkout; }
    public CardPayments cardPayments() { return cardPayments; }
    public Cardholders cardholders() { return cardholders; }
    public Cards cards() { return cards; }
    public Esim esim() { return esim; }
    public Airtime airtime() { return airtime; }
    public Wallet wallet() { return wallet; }

    // ---------------------------------------------------------------------------------------------- transport

    private static final class HttpTransport implements Transport {
        private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

        @Override
        public Response send(String method, String url, Map<String, String> headers, String body, Duration timeout) {
            HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url)).timeout(timeout);
            headers.forEach(rb::header);
            rb.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            try {
                HttpResponse<byte[]> r = client.send(rb.build(), HttpResponse.BodyHandlers.ofByteArray());
                return new Response(r.statusCode(), r.body(), r.headers().firstValue("Content-Type").orElse(""));
            } catch (HttpTimeoutException e) {
                throw new CoopFinNetworkException("The request timed out.", 0, null);
            } catch (IOException e) {
                throw new CoopFinNetworkException("Network error: " + e.getMessage(), 0, null);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CoopFinNetworkException("The request was interrupted.", 0, null);
            }
        }
    }

    /** The API may print PHP warnings before the JSON: decode from the first brace. */
    private static JsonObject decode(byte[] raw) {
        String text = new String(raw, StandardCharsets.UTF_8);
        int i = text.indexOf('{');
        if (i < 0) return null;
        try {
            JsonElement e = JsonParser.parseString(text.substring(i));
            return e.isJsonObject() ? e.getAsJsonObject() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String str(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
    }

    private static String message(JsonObject d, int status) {
        String m = str(d, "message");
        if (m != null && !m.isEmpty()) return m;
        if (d != null && d.has("messages") && d.get("messages").isJsonArray() && d.getAsJsonArray("messages").size() > 0) {
            JsonArray a = d.getAsJsonArray("messages");
            StringBuilder sb = new StringBuilder();
            for (JsonElement e : a) { if (sb.length() > 0) sb.append(' '); sb.append(e.getAsString()); }
            return sb.toString();
        }
        return "Request failed (HTTP " + status + ").";
    }

    private synchronized String authenticate(boolean force) {
        if (!force && token != null && System.currentTimeMillis() < tokenExpires) return token;
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json");
        h.put("Accept", "application/json");
        JsonObject payload = new JsonObject();
        payload.addProperty("api_key", key);
        payload.addProperty("secret_key", secret);
        Response r = transport.send("POST", base + "/v1/" + environment + "/token", h, payload.toString(), timeout);
        JsonObject d = decode(r.body);
        String t = str(d, "token");
        if (t == null || t.isEmpty()) {
            String m = str(d, "message");
            throw new AuthenticationException(m != null ? m : "Authentication failed: check your API key and secret key, and that they belong to the " + environment + " environment.", r.status, d);
        }
        long ttl = 86400;
        if (d.has("expires_in") && d.get("expires_in").isJsonPrimitive()) ttl = Math.max(60, d.get("expires_in").getAsLong() - 300);
        else ttl = ttl - 300;
        token = t;
        tokenExpires = System.currentTimeMillis() + ttl * 1000;
        return token;
    }

    private static String query(Map<String, ?> q) {
        if (q == null) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, ?> e : q.entrySet()) {
            if (e.getValue() == null || String.valueOf(e.getValue()).isEmpty()) continue;
            sb.append(sb.length() == 0 ? '?' : '&')
              .append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8)).append('=')
              .append(URLEncoder.encode(String.valueOf(e.getValue()), StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    private static Map<String, String> q(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private Response call(String method, String path, Map<String, ?> query, Object body, boolean binary) {
        String url = base + "/v1/" + environment + path + query(query);
        String json = body == null ? null : GSON.toJson(body);
        Response r = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Authorization", "Bearer " + authenticate(attempt == 1));
            h.put("Content-Type", "application/json");
            h.put("Accept", "application/json");
            r = transport.send(method.toUpperCase(), url, h, json, timeout);
            if (r.status != 401) break; // an expired token: renew it once and retry
        }
        if (binary && r.status >= 200 && r.status < 300 && r.contentType.toLowerCase().startsWith("image/")) return r;
        JsonObject d = decode(r.body);
        if (r.status < 200 || r.status >= 300 || d == null || "error".equals(str(d, "status"))) {
            String m = message(d, r.status);
            throw r.status == 401 ? new AuthenticationException(m, r.status, d) : new CoopFinNetworkException(m, r.status, d);
        }
        return new Response(r.status, r.body, r.contentType);
    }

    /** Calls any endpoint. {@code path} is relative to /v1/{environment}, e.g. "/wallet/get_balance". */
    public JsonObject request(String method, String path, Map<String, ?> query, Object body) {
        return decode(call(method, path, query, body, false).body);
    }

    // ---------------------------------------------------------------------------------------------- services

    private static String brand(String b) {
        String v = b == null ? "" : b.toLowerCase();
        if (!v.equals("visa") && !v.equals("mastercard")) throw new IllegalArgumentException("brand must be 'visa' or 'mastercard'.");
        return v;
    }

    /** Hosted payment page (MonCash, USDT, USDC). */
    public final class Checkout {
        /** Creates a hosted checkout session: send your customer to checkout_url. Same order_id and amount returns the same session. */
        public JsonObject createSession(Map<String, ?> params) { return request("POST", "/payment/checkout/create_session", null, params); }
        /** Reads a session and its payments by your order_id. "paid" is true once a payment succeeded. */
        public JsonObject getSession(String orderId) { return request("GET", "/payment/checkout/get_session", q("order_id", orderId), null); }
        /** Cancels the subscription of an order (live only). By default it runs until the end of the paid period; pass false to stop now (no refund). */
        public JsonObject cancelSubscription(String orderId, boolean atPeriodEnd) { return request("POST", "/payment/checkout/cancel_subscription", null, Map.of("order_id", orderId, "at_period_end", atPeriodEnd)); }
    }

    /** Visa and Mastercard payments from your customers (not the cards you issue). Live needs the Card payments service. */
    public final class CardPayments {
        /** Card payment: send your customer to the returned payment_url (card page only). Amount in USD, your own unique reference_id. Add interval "month" or "year" (with email, live only) for a subscription. */
        public JsonObject create(Map<String, ?> params) { return request("POST", "/payment/card/create_payment", null, params); }
        /** Reads a card payment by your reference_id: payment_status is pending, success or failed; paid is true once it succeeded. */
        public JsonObject get(String referenceId) { return request("GET", "/payment/card/get_payment", q("reference_id", referenceId), null); }
    }

    public final class Cardholders {
        /** Registers a cardholder (KYC data and image URLs). Required before issuing a card. */
        public JsonObject create(Map<String, ?> params) { return request("POST", "/cardholder/create_cardholder", null, params); }
        public JsonObject get(String cardholderId) { return request("GET", "/cardholder/get_cardholder", q("cardholder_id", cardholderId), null); }
    }

    /** Virtual cards. The first argument is the brand: "visa" or "mastercard". */
    public final class Cards {
        /** Issues a virtual card: cardholder_id, reference (optional). Visa returns the card details once, here only. */
        public JsonObject create(String brand, Map<String, ?> params) { return request("POST", "/" + brand(brand) + "/create_virtualcard", null, params); }
        /** Card details and balance. {@code full} adds the number and CVV (read at the issuer, never stored by us). */
        public JsonObject get(String brand, String cardId, boolean full) { return request("GET", "/" + brand(brand) + "/get_virtualcard", q("card_id", cardId, "full", full ? "1" : null), null); }
        /** Funds a card from your wallet: card_id, amount, reference (optional). A Visa top-up may answer "pending". */
        public JsonObject fund(String brand, Map<String, ?> params) {
            String b = brand(brand);
            return request("POST", "/" + b + "/" + (b.equals("visa") ? "fund_card" : "fund_virtualcard"), null, params);
        }
        /** Status of a Visa top-up, by requestId or reference (pass null for the other). */
        public JsonObject fundStatus(String requestId, String reference) { return request("GET", "/visa/get_fund", q("request_id", requestId, "reference", reference), null); }
        public JsonObject transactions(String brand, String cardId, Integer page) { return request("GET", "/" + brand(brand) + "/get_virtualcard_transactions", q("card_id", cardId, "page", page == null ? null : String.valueOf(page)), null); }
        /** Mastercard company limits (and the card's usage when cardId is not null). */
        public JsonObject limits(String cardId) { return request("GET", "/mastercard/get_limits", q("card_id", cardId), null); }
    }

    public final class Esim {
        /** Without country: the covered countries. With it: the plans that cover it, with prices. */
        public JsonObject plans(String country) { return request("GET", "/esim/plans", q("country", country), null); }
        /** Orders an eSIM. Pass a unique "reference" (idempotency). Optional "customer_email" receives the install code. */
        public JsonObject order(Map<String, ?> params) { return request("POST", "/esim/order", null, params); }
        /** One order (by ref) with its install code and remaining data, or your latest orders when ref is null. */
        public JsonObject status(String ref) { return request("GET", "/esim/status", q("ref", ref), null); }
        /** The install QR code of a ready eSIM, as PNG bytes. */
        public byte[] qr(String ref) { return call("GET", "/esim/qr", q("ref", ref), null, true).body; }
    }

    public final class Airtime {
        public JsonObject operators(String country, String phone) { return request("GET", "/airtime/operators", q("country", country, "phone", phone), null); }
        /** Sends a top-up. Pass a unique "reference" (idempotency). */
        public JsonObject send(Map<String, ?> params) { return request("POST", "/airtime/send", null, params); }
        public JsonObject status(String ref) { return request("GET", "/airtime/status", q("ref", ref), null); }
    }

    public final class Wallet {
        public JsonObject balance() { return request("GET", "/wallet/get_balance", null, null); }
    }
}
