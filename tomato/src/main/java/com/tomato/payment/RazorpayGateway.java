package com.tomato.payment;

import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.razorpay.Utils;
import org.json.JSONObject;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/** All Razorpay SDK usage is here. */
@Component
public class RazorpayGateway {
    private final String keyId;
    private final String keySecret;

    RazorpayGateway(@Value("${tomato.razorpay-key-id}") String keyId,
                    @Value("${tomato.razorpay-key-secret}") String keySecret) {
        this.keyId = keyId;
        this.keySecret = keySecret;
    }

    /** Creates a Razorpay order when keys are configured, otherwise returns null (mock mode). */
    public String createOrder(Long orderId, BigDecimal rupees) {
        if (keyId.isBlank()) return null;
        try {
            JSONObject request = new JSONObject()
                    .put("amount", rupees.movePointRight(2).longValueExact()) // paise
                    .put("currency", "INR")
                    .put("receipt", "order_" + orderId);
            return new RazorpayClient(keyId, keySecret).orders.create(request).get("id");
        } catch (RazorpayException e) {
            LoggerFactory.getLogger(getClass()).warn("Razorpay order creation failed: {}", e.getMessage());
            return null;
        }
    }

    /** HMAC-SHA256 check done by the SDK. */
    public boolean signatureMatches(String payload, String signature, String secret) {
        try {
            return Utils.verifyWebhookSignature(payload, signature, secret);
        } catch (RazorpayException e) {
            return false;
        }
    }
}
