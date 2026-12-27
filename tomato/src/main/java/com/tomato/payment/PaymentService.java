package com.tomato.payment;

import com.tomato.common.ApiException;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Service
public class PaymentService {
    private final OrderRepository orders;
    private final WebhookEventRepository events;

    PaymentService(OrderRepository orders, WebhookEventRepository events) {
        this.orders = orders;
        this.events = events;
    }

    /** Returns false if this event was already processed. */
    @Transactional
    public boolean markPaid(String eventId, Long orderId, BigDecimal amount) {
        // locking the order makes two deliveries of the same event run one after the other
        Order order = orders.lockById(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        if (events.existsById(eventId)) return false;
        if (order.total.compareTo(amount) != 0) throw ApiException.badRequest("Amount does not match order total");
        events.save(new WebhookEvent(eventId));
        order.paid = true;
        return true;
    }
}
