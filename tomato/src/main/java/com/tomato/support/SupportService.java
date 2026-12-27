package com.tomato.support;

import com.tomato.auth.AuthUser;
import com.tomato.order.Order;
import com.tomato.order.OrderService;
import com.tomato.tracking.TrackingService;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.*;

/**
 * The model can only learn about an order by calling the get_order tool, which reads the database
 * and checks ownership. Without an API key (or on any failure) a template answer is built from the same data.
 */
@Service
public class SupportService {
    public record Facts(Long orderId, String status, boolean paid, boolean riderAssigned, Long etaSeconds,
                        DelayReason delayReason) {}
    public record Answer(String answer, Long orderId, String status, DelayReason delayReason, String source) {}

    private final OrderService orders;
    private final TrackingService tracking;
    private final JsonMapper json;
    private final String apiKey;
    private final String model;
    private final RestClient http = RestClient.create("https://api.anthropic.com");

    SupportService(OrderService orders, TrackingService tracking, JsonMapper json,
                   @Value("${tomato.anthropic-api-key}") String apiKey,
                   @Value("${tomato.anthropic-model}") String model) {
        this.orders = orders;
        this.tracking = tracking;
        this.json = json;
        this.apiKey = apiKey;
        this.model = model;
    }

    public Answer ask(AuthUser caller, Long orderId, String question) {
        Facts facts = getOrder(caller, orderId);
        if (!apiKey.isBlank()) {
            try {
                String text = askModel(caller, orderId, question);
                if (text != null) return answer(text, facts, "llm");
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(getClass()).warn("LLM call failed: {}", e.getMessage());
            }
        }
        return answer(template(facts), facts, "rules");
    }

    private Answer answer(String text, Facts f, String source) {
        return new Answer(text, f.orderId(), f.status(), f.delayReason(), source);
    }

    /** The one tool. OrderService.get throws if the order is not the caller's. */
    private Facts getOrder(AuthUser caller, Long orderId) {
        Order o = orders.get(caller, orderId);
        return new Facts(o.id, o.status.name(), o.paid, o.riderId != null,
                tracking.snapshot(o).etaSeconds(), DelayReason.of(o, Instant.now()));
    }

    private String template(Facts f) {
        String text = "Order " + f.orderId() + " is " + f.status() + ".";
        if (f.etaSeconds() != null) text += " Estimated arrival in " + Math.max(1, f.etaSeconds() / 60) + " minutes.";
        if (f.delayReason() != DelayReason.ON_TIME) text += " It is late because " + f.delayReason().text + ".";
        return text;
    }

    /** Tool-use loop. Returns null if the model answered without reading the order. */
    private String askModel(AuthUser caller, Long orderId, String question) {
        var tool = Map.of("name", "get_order",
                "description", "Read the live status, ETA and delay reason of the customer's order",
                "input_schema", Map.of("type", "object", "properties", Map.of()));
        List<Object> messages = new ArrayList<>(List.of(Map.of("role", "user", "content", question)));
        boolean toolUsed = false;

        for (int turn = 0; turn < 3; turn++) {
            Map<?, ?> reply = http.post().uri("/v1/messages")
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", "2023-06-01")
                    .body(Map.of("model", model, "max_tokens", 2000, "tools", List.of(tool), "messages", messages,
                            "system", "You are food delivery support. Always call get_order first. "
                                    + "Use only facts from the tool; never guess a status, time or reason. Answer in 2 sentences."))
                    .retrieve().body(Map.class);
            List<?> content = (List<?>) reply.get("content");
            List<Object> results = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            for (Object item : content) {
                Map<?, ?> block = (Map<?, ?>) item;
                if ("text".equals(block.get("type"))) text.append(block.get("text"));
                if ("tool_use".equals(block.get("type"))) {
                    results.add(Map.of("type", "tool_result", "tool_use_id", block.get("id"),
                            "content", json.writeValueAsString(getOrder(caller, orderId))));
                }
            }
            if (results.isEmpty()) return toolUsed && !text.isEmpty() ? text.toString() : null;
            toolUsed = true;
            messages.add(Map.of("role", "assistant", "content", content));
            messages.add(Map.of("role", "user", "content", results));
        }
        return null;
    }
}
