package com.tomato;

import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Starts the real app once and calls it over HTTP. Needs Redis; the database is in-memory H2 by default. */
abstract class TestSupport {
    static final ConfigurableApplicationContext APP = SpringApplication.run(TomatoApplication.class,
            "--server.port=0",
            "--spring.datasource.url=" + env("TEST_DB_URL", "jdbc:h2:mem:tomato;MODE=MySQL;DB_CLOSE_DELAY=-1"),
            "--spring.datasource.username=" + env("TEST_DB_USER", "sa"),
            "--spring.datasource.password=" + env("TEST_DB_PASSWORD", ""),
            "--spring.jpa.hibernate.ddl-auto=create-drop",
            "--spring.data.redis.database=15",
            "--tomato.eval-enabled=true",
            "--tomato.offer-seconds=3",
            "--tomato.rate-limit-per-minute=10000",
            "--tomato.admin-email=admin@test.com",
            "--tomato.admin-password=admin-pass-1");

    static {
        APP.getBean(StringRedisTemplate.class).getConnectionFactory().getConnection().serverCommands().flushDb();
    }

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static final String BASE = "http://localhost:" + APP.getEnvironment().getProperty("local.server.port");
    private static final AtomicInteger AREA = new AtomicInteger();

    record Actor(long id, String token) {}
    record Reply(int status, JsonNode body) {}
    record World(double lat, List<Actor> riders, Actor restaurant, Actor customer) {}

    static String env(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }

    static Reply call(String method, String path, String token, String body, String... headers) {
        try {
            var request = HttpRequest.newBuilder(URI.create(BASE + path))
                    .header("Content-Type", "application/json")
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(body));
            if (token != null) request.header("Authorization", "Bearer " + token);
            if (headers.length > 0) request.headers(headers);
            var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
            JsonNode json = response.body().startsWith("{") ? JSON.readTree(response.body()) : null;
            return new Reply(response.statusCode(), json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Each test gets its own patch of the map, so riders from other tests are out of range. */
    static World world(int riders, int capacity) {
        double lat = 10 + AREA.incrementAndGet();
        JsonNode body = call("POST", "/api/eval/actors", null, """
                {"riders":%d,"restaurants":1,"customers":1,"near":{"lat":%f,"lng":77.6},"rider_capacity":%d}"""
                .formatted(riders, lat, capacity)).body();
        List<Actor> list = body.get("riders").values().stream().map(TestSupport::actor).toList();
        return new World(lat, list, actor(body.get("restaurants").get(0)), actor(body.get("customers").get(0)));
    }

    static Actor actor(JsonNode n) {
        return new Actor(n.get("id").asLong(), n.get("token").asString());
    }

    static void ping(World w, Actor rider, double offset) {
        call("POST", "/api/riders/" + rider.id() + "/location", rider.token(),
                "{\"lat\":%f,\"lng\":77.6}".formatted(w.lat() + offset));
    }

    static Reply createOrder(World w, String key, int price) {
        return call("POST", "/api/orders", w.customer().token(), """
                {"restaurant_id":%d,"items":[{"name":"dosa","qty":1,"price":%d}]}"""
                .formatted(w.restaurant().id(), price), "Idempotency-Key", key);
    }

    static long newOrder(World w) {
        return createOrder(w, UUID.randomUUID().toString(), 250).body().get("id").asLong();
    }

    static Reply status(long orderId, Actor actor, String status) {
        return call("POST", "/api/orders/" + orderId + "/status", actor.token(), "{\"status\":\"" + status + "\"}");
    }

    static JsonNode order(World w, long id) {
        return call("GET", "/api/orders/" + id, w.customer().token(), null).body();
    }

    static Reply webhook(String eventId, long orderId, int amount, String secret) {
        String raw = """
                {"id":"%s","type":"payment.succeeded","data":{"order_id":%d,"amount":%d}}"""
                .formatted(eventId, orderId, amount);
        try {
            long t = System.currentTimeMillis() / 1000;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(), "HmacSHA256"));
            String v1 = HexFormat.of().formatHex(mac.doFinal((t + "." + raw).getBytes()));
            return call("POST", "/api/payments/webhook", null, raw, "X-Signature", "t=" + t + ",v1=" + v1);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Pays, accepts and marks ready: the order then goes to dispatch. */
    static long readyOrder(World w) {
        long id = newOrder(w);
        webhook(UUID.randomUUID().toString(), id, 250, "whsec_aiopen_r2_test");
        status(id, w.restaurant(), "ACCEPTED");
        status(id, w.restaurant(), "READY");
        return id;
    }

    static List<JsonNode> offers(Actor rider) {
        return call("GET", "/api/riders/" + rider.id() + "/offers", rider.token(), null)
                .body().get("offers").values().stream().toList();
    }

    static Reply accept(Actor rider, JsonNode offer) {
        return call("POST", "/api/riders/" + rider.id() + "/offers/" + offer.get("offer_id").asLong() + "/accept",
                rider.token(), null);
    }

    static JsonNode waitForOffer(Actor rider) {
        for (int i = 0; i < 150; i++) {
            var list = offers(rider);
            if (!list.isEmpty()) return list.getFirst();
            sleep(100);
        }
        throw new AssertionError("No offer arrived for rider " + rider.id());
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
