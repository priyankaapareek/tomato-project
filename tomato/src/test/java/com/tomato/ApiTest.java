package com.tomato;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;

class ApiTest extends TestSupport {

    @Test
    void errorsHaveOneFormat() {
        World w = world(1, 1);
        Reply noLogin = call("GET", "/api/orders/1", null, null);
        assertEquals(401, noLogin.status());
        assertEquals("UNAUTHORIZED", noLogin.body().at("/error/code").asString());

        Reply noKey = call("POST", "/api/orders", w.customer().token(), "{\"restaurant_id\":1}");
        assertEquals(400, noKey.status());
        assertNotNull(noKey.body().at("/error/message").asString());

        assertEquals(403, call("GET", "/api/riders/999999/offers", w.customer().token(), null).status());
        assertEquals(404, call("GET", "/api/nothing", w.customer().token(), null).status());
    }

    @Test
    void registerAndLogin() {
        Reply created = call("POST", "/api/auth/register", null,
                "{\"email\":\"a@test.com\",\"password\":\"password1\",\"role\":\"CUSTOMER\"}");
        assertEquals(201, created.status());
        assertEquals(200, call("POST", "/api/auth/login", null,
                "{\"email\":\"a@test.com\",\"password\":\"password1\"}").status());
        assertEquals(401, call("POST", "/api/auth/login", null,
                "{\"email\":\"a@test.com\",\"password\":\"wrong-pass\"}").status());
        assertEquals(403, call("POST", "/api/auth/register", null,
                "{\"email\":\"b@test.com\",\"password\":\"password1\",\"role\":\"ADMIN\"}").status());
    }

    @Test
    void orderCreationIsIdempotent() {
        World w = world(0, 1);
        Reply first = createOrder(w, "key-1", 250);
        Reply retry = createOrder(w, "key-1", 250);
        assertEquals(201, first.status());
        assertEquals(200, retry.status());
        assertEquals(first.body().get("id"), retry.body().get("id"));
        assertEquals(422, createOrder(w, "key-1", 999).status());
    }

    @Test
    void onlyLegalTransitionsAndOnlyAfterPayment() {
        World w = world(0, 1);
        long id = newOrder(w);
        assertEquals(409, status(id, w.restaurant(), "READY").status());
        assertEquals("PAYMENT_REQUIRED", status(id, w.restaurant(), "ACCEPTED").body().at("/error/code").asString());
        assertEquals(403, status(id, w.customer(), "ACCEPTED").status());
        assertEquals(200, status(id, w.customer(), "CANCELLED").status());
        assertEquals(409, status(id, w.restaurant(), "ACCEPTED").status());
    }

    @Test
    void webhookIsVerifiedAndProcessedOnce() {
        World w = world(0, 1);
        long id = newOrder(w);
        assertEquals(401, webhook("evt-1", id, 250, "wrong-secret").status());
        assertEquals(400, webhook("evt-bad", id, 1, "whsec_aiopen_r2_test").status());
        assertEquals("processed", webhook("evt-1", id, 250, "whsec_aiopen_r2_test").body().get("status").asString());
        assertEquals("duplicate", webhook("evt-1", id, 250, "whsec_aiopen_r2_test").body().get("status").asString());
        assertTrue(order(w, id).get("paid").asBoolean());
    }

    @Test
    void fullDeliveryFlow() {
        World w = world(1, 1);
        Actor rider = w.riders().getFirst();
        ping(w, rider, 0.001);
        long id = readyOrder(w);

        assertEquals(200, accept(rider, waitForOffer(rider)).status());
        assertEquals(rider.id(), order(w, id).get("rider_id").asLong());
        assertEquals(200, status(id, rider, "PICKED_UP").status());
        assertEquals(200, status(id, rider, "DELIVERED").status());
        assertEquals("DELIVERED", order(w, id).get("status").asString());
    }

    @Test
    void ignoredOfferMovesToNextRider() {
        World w = world(2, 1);
        Actor near = w.riders().get(0);
        Actor far = w.riders().get(1);
        ping(w, near, 0.001);
        ping(w, far, 0.02);
        readyOrder(w);

        var ignored = waitForOffer(near);      // nearest rider first
        var next = waitForOffer(far);          // after the timeout
        assertEquals(409, accept(near, ignored).status());
        assertEquals(200, accept(far, next).status());
    }

    @Test
    void silentRiderGetsNoOffer() {
        World w = world(1, 1);
        Actor rider = w.riders().getFirst();
        ping(w, rider, 0.001);
        // pretend the last ping was two minutes ago
        APP.getBean(StringRedisTemplate.class).opsForZSet()
                .add("riders:seen", String.valueOf(rider.id()), System.currentTimeMillis() - 120_000);
        readyOrder(w);
        sleep(1500);
        assertTrue(offers(rider).isEmpty());
    }

    @Test
    void trackingStreamSendsStatusLocationAndEta() throws Exception {
        World w = world(1, 1);
        Actor rider = w.riders().getFirst();
        ping(w, rider, 0.001);
        long id = readyOrder(w);
        accept(rider, waitForOffer(rider));

        var request = HttpRequest.newBuilder(URI.create(BASE + "/api/orders/" + id + "/track"))
                .header("Authorization", "Bearer " + w.customer().token()).build();
        var response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var reader = new BufferedReader(new InputStreamReader(response.body()))) {
            String line;
            do {
                line = reader.readLine();
            } while (line != null && !line.startsWith("data:"));
            var update = JSON.readTree(line.substring(5));
            assertEquals("READY", update.get("status").asString());
            assertTrue(update.get("eta_seconds").asLong() > 0);
            assertNotNull(update.at("/rider_location/lat"));
        }
    }

    @Test
    void supportAnswersFromRealData() {
        World w = world(0, 1);
        long id = newOrder(w);
        Reply reply = call("POST", "/api/support/ask", w.customer().token(), "{\"question\":\"where is my order?\"}");
        assertEquals(200, reply.status());
        assertEquals("PLACED", reply.body().get("status").asString());
        assertEquals(id, reply.body().get("order_id").asLong());

        World other = world(0, 1);
        assertEquals(403, call("POST", "/api/support/ask", other.customer().token(),
                "{\"question\":\"where?\",\"order_id\":" + id + "}").status());
    }

    @Test
    void docsAndAdminEndpoint() {
        assertEquals(200, call("GET", "/v3/api-docs", null, null).status());
        assertEquals(302, call("GET", "/docs", null, null).status());
        String token = call("POST", "/api/auth/login", null,
                "{\"email\":\"admin@test.com\",\"password\":\"admin-pass-1\"}").body().get("token").asString();
        assertEquals(200, call("GET", "/api/support/delays", token, null).status());
    }
}
