package com.tomato.payment;

import com.tomato.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.Map;

@RestController
public class PaymentController {
    public record Data(Long orderId, BigDecimal amount) {}
    public record Event(String id, String type, Data data) {}

    private final PaymentService service;
    private final RazorpayGateway razorpay;
    private final JsonMapper json;
    private final String secret;

    PaymentController(PaymentService service, RazorpayGateway razorpay, JsonMapper json,
                      @Value("${tomato.webhook-secret}") String secret) {
        this.service = service;
        this.razorpay = razorpay;
        this.json = json;
        this.secret = secret;
    }

    /** The body is read as a raw string because the signature covers the exact bytes sent. */
    @PostMapping("/api/payments/webhook")
    Map<String, String> webhook(@RequestHeader(value = "X-Signature", defaultValue = "") String header,
                                @RequestBody String raw) {
        verify(header, raw);
        Event event;
        try {
            event = json.readValue(raw, Event.class);
        } catch (JacksonException e) {
            throw ApiException.badRequest("Invalid JSON");
        }
        if (!"payment.succeeded".equals(event.type())) return Map.of("status", "ignored");
        if (event.id() == null || event.data() == null || event.data().orderId() == null || event.data().amount() == null) {
            throw ApiException.badRequest("id, data.order_id and data.amount are required");
        }
        boolean first = service.markPaid(event.id(), event.data().orderId(), event.data().amount());
        return Map.of("status", first ? "processed" : "duplicate");
    }

    /** Header format: t=<unix seconds>,v1=<hex hmac of "t.body"> */
    private void verify(String header, String raw) {
        String[] parts = header.split(",");
        if (parts.length == 2 && parts[0].startsWith("t=") && parts[1].startsWith("v1=")) {
            String t = parts[0].substring(2);
            boolean fresh = t.matches("\\d{1,12}")
                    && Math.abs(System.currentTimeMillis() / 1000 - Long.parseLong(t)) <= 300;
            if (fresh && razorpay.signatureMatches(t + "." + raw, parts[1].substring(3), secret)) return;
        }
        throw new ApiException(HttpStatus.UNAUTHORIZED, "BAD_SIGNATURE", "Invalid webhook signature");
    }
}
