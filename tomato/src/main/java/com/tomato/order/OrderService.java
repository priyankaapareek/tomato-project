package com.tomato.order;

import com.tomato.auth.AuthUser;
import com.tomato.auth.Role;
import com.tomato.auth.User;
import com.tomato.auth.UserRepository;
import com.tomato.common.ApiException;
import com.tomato.dispatch.OfferRepository;
import com.tomato.payment.RazorpayGateway;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;

@Service
public class OrderService {
    /** created = false means this was a retry and we returned the earlier order. */
    public record Result(Order order, boolean created) {}

    private final OrderRepository orders;
    private final UserRepository users;
    private final OfferRepository offers;
    private final RazorpayGateway razorpay;

    OrderService(OrderRepository orders, UserRepository users, OfferRepository offers, RazorpayGateway razorpay) {
        this.orders = orders;
        this.users = users;
        this.offers = offers;
        this.razorpay = razorpay;
    }

    // Not @Transactional on purpose: a duplicate-key error must not poison the follow-up read.
    public Result create(AuthUser caller, String key, OrderController.CreateOrder request) {
        caller.require(Role.CUSTOMER);
        if (key.isBlank() || key.length() > 100) throw ApiException.badRequest("Idempotency-Key must be 1-100 characters");

        var existing = orders.findByCustomerIdAndIdempotencyKey(caller.id(), key);
        if (existing.isPresent()) return replay(existing.get(), request);

        User restaurant = users.findById(request.restaurantId())
                .filter(u -> u.role == Role.RESTAURANT)
                .orElseThrow(() -> ApiException.notFound("Restaurant"));
        User customer = users.findById(caller.id()).orElseThrow(() -> ApiException.notFound("Customer"));

        Order order = new Order();
        order.customerId = customer.id;
        order.restaurantId = restaurant.id;
        order.total = total(request);
        order.pickupLat = restaurant.lat;
        order.pickupLng = restaurant.lng;
        order.dropLat = request.location() == null ? customer.lat : request.location().lat();
        order.dropLng = request.location() == null ? customer.lng : request.location().lng();
        order.idempotencyKey = key;
        order.requestHash = Objects.hash(request);
        try {
            orders.saveAndFlush(order);
        } catch (DataIntegrityViolationException sameKeyAtSameTime) {
            return replay(orders.findByCustomerIdAndIdempotencyKey(caller.id(), key).orElseThrow(() -> sameKeyAtSameTime), request);
        }
        String razorpayOrderId = razorpay.createOrder(order.id, order.total);
        if (razorpayOrderId != null) {
            order.razorpayOrderId = razorpayOrderId;
            order = orders.save(order);
        }
        return new Result(order, true);
    }

    private Result replay(Order order, OrderController.CreateOrder request) {
        if (order.requestHash != Objects.hash(request)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was used with a different body");
        }
        return new Result(order, false);
    }

    private BigDecimal total(OrderController.CreateOrder request) {
        BigDecimal total = request.items() == null || request.items().isEmpty()
                ? request.total()
                : request.items().stream()
                        .map(i -> i.price().multiply(BigDecimal.valueOf(i.quantity() == null ? 1 : i.quantity())))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total == null || total.signum() <= 0) throw ApiException.badRequest("Send items with prices, or a total above 0");
        return total.setScale(2, RoundingMode.HALF_UP);
    }

    /** Returns the order only to people who are part of it. */
    public Order get(AuthUser caller, Long id) {
        Order order = orders.findById(id).orElseThrow(() -> ApiException.notFound("Order"));
        requireParticipant(caller, order);
        return order;
    }

    @Transactional
    public Order changeStatus(AuthUser caller, Long id, OrderStatus next) {
        Order order = orders.lockById(id).orElseThrow(() -> ApiException.notFound("Order"));
        requireParticipant(caller, order);
        if (!order.status.canMoveTo(next)) {
            throw ApiException.conflict("ILLEGAL_TRANSITION", "Cannot move from " + order.status + " to " + next);
        }
        if (!order.status.allows(caller.role(), next)) throw ApiException.forbidden();
        if (next == OrderStatus.ACCEPTED && !order.paid) {
            throw ApiException.conflict("PAYMENT_REQUIRED", "Order is not paid yet");
        }
        if (next == OrderStatus.PICKED_UP && order.riderId == null) {
            throw ApiException.conflict("NO_RIDER", "No rider has accepted this order");
        }
        order.status = next;
        switch (next) {
            case ACCEPTED -> order.acceptedAt = Instant.now();
            case READY -> order.readyAt = Instant.now();
            case PICKED_UP -> order.pickedUpAt = Instant.now();
            case DELIVERED -> order.deliveredAt = Instant.now();
            case CANCELLED -> offers.cancelPending(order.id);
            default -> { }
        }
        return order;
    }

    private void requireParticipant(AuthUser caller, Order order) {
        Long allowed = switch (caller.role()) {
            case CUSTOMER -> order.customerId;
            case RESTAURANT -> order.restaurantId;
            case RIDER -> order.riderId;
            case ADMIN -> caller.id();
        };
        if (!caller.id().equals(allowed)) throw ApiException.forbidden();
    }
}
