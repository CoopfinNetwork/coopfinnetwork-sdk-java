package com.coopfinnetwork.sdk;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CoopFinNetworkTest {
    static CoopFinNetwork.Response json(int status, String body) {
        return new CoopFinNetwork.Response(status, body.getBytes(StandardCharsets.UTF_8), "application/json");
    }

    @Test
    void routesCardsAndReusesTheToken() {
        List<String> seen = new ArrayList<>();
        int[] tokens = {0};
        CoopFinNetwork cfn = CoopFinNetwork.builder("k", "s").baseUrl("https://api.test").environment("live").transport((m, u, h, b, t) -> {
            if (u.endsWith("/token")) { tokens[0]++; return json(200, "{\"token\":\"T1\"}"); }
            assertEquals("Bearer T1", h.get("Authorization"));
            seen.add(m + " " + u.replace("https://api.test/v1/live", ""));
            return json(200, "<br />Warning\n{\"status\":\"success\"}");
        }).build();
        cfn.cardholders().get("ch_1");
        cfn.cards().create("Visa", Map.of("cardholder_id", "ch_1"));
        cfn.cards().get("mastercard", "vc_1", true);
        cfn.cards().fund("visa", Map.of("card_id", "vc_1", "amount", 25));
        cfn.cards().fund("mastercard", Map.of("card_id", "vc_2", "amount", 10));
        cfn.cards().fundStatus(null, "r9");
        cfn.checkout().getSession("o 1");
        assertEquals(1, tokens[0]);
        assertEquals(List.of(
            "GET /cardholder/get_cardholder?cardholder_id=ch_1",
            "POST /visa/create_virtualcard",
            "GET /mastercard/get_virtualcard?card_id=vc_1&full=1",
            "POST /visa/fund_card",
            "POST /mastercard/fund_virtualcard",
            "GET /visa/get_fund?reference=r9",
            "GET /payment/checkout/get_session?order_id=o+1"), seen);
        assertThrows(IllegalArgumentException.class, () -> cfn.cards().create("amex", Map.of()));
    }

    @Test
    void errorsAndTokenRenewal() {
        int[] n = {0};
        CoopFinNetwork cfn = CoopFinNetwork.builder("k", "s").baseUrl("https://api.test").transport((m, u, h, b, t) -> {
            if (u.endsWith("/token")) return json(200, "{\"token\":\"T" + (++n[0]) + "\"}");
            if ("Bearer T1".equals(h.get("Authorization"))) return json(401, "{\"status\":\"error\",\"message\":\"The token has expired\"}");
            if (u.contains("/esim/qr")) return new CoopFinNetwork.Response(200, new byte[]{(byte) 0x89, 'P', 'N', 'G'}, "image/png");
            return json(400, "{\"status\":\"error\",\"messages\":[\"Invalid email address.\",\"amount is required\"]}");
        }).build();
        CoopFinNetworkException e = assertThrows(CoopFinNetworkException.class, () -> cfn.checkout().createSession(Map.of()));
        assertEquals(400, e.getStatus());
        assertEquals("Invalid email address. amount is required", e.getMessage());
        assertEquals(2, n[0]);
        assertEquals(4, cfn.esim().qr("ESM1").length);
    }

    @Test
    void badKeysAndValidation() {
        CoopFinNetwork cfn = CoopFinNetwork.builder("k", "s").transport((m, u, h, b, t) -> json(200, "{\"status\":\"error\",\"message\":\"Invalid secret_key or public_key.\"}")).build();
        assertThrows(AuthenticationException.class, () -> cfn.wallet().balance());
        assertThrows(IllegalArgumentException.class, () -> CoopFinNetwork.builder("k", "").build());
        assertEquals("sandbox", cfn.environment());
    }
}
