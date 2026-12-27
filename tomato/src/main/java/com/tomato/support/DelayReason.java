package com.tomato.support;

import com.tomato.order.Order;

import java.time.Duration;
import java.time.Instant;

/** Delay reasons come from timestamps with fixed rules, so they are predictable and testable. */
public enum DelayReason {
    ON_TIME("it is on time"),
    PAYMENT_PENDING("the payment has not been confirmed"),
    RESTAURANT_NOT_ACCEPTED("the restaurant has not accepted it yet"),
    SLOW_PREPARATION("the kitchen is taking longer than usual"),
    NO_RIDER_AVAILABLE("we are still looking for a rider"),
    SLOW_PICKUP("the rider has not picked it up yet"),
    SLOW_DELIVERY("the ride is taking longer than usual");

    public final String text;

    DelayReason(String text) {
        this.text = text;
    }

    public static DelayReason of(Order o, Instant now) {
        return switch (o.status) {
            case PLACED -> older(o.createdAt, 3, now) ? (o.paid ? RESTAURANT_NOT_ACCEPTED : PAYMENT_PENDING) : ON_TIME;
            case ACCEPTED -> older(o.acceptedAt, 20, now) ? SLOW_PREPARATION : ON_TIME;
            case READY -> !older(o.readyAt, o.riderId == null ? 2 : 10, now) ? ON_TIME
                    : o.riderId == null ? NO_RIDER_AVAILABLE : SLOW_PICKUP;
            case PICKED_UP -> older(o.pickedUpAt, 30, now) ? SLOW_DELIVERY : ON_TIME;
            case DELIVERED, CANCELLED -> ON_TIME;
        };
    }

    private static boolean older(Instant since, int minutes, Instant now) {
        return Duration.between(since, now).toMinutes() >= minutes;
    }
}
