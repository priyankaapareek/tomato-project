package com.tomato.dispatch;

import com.tomato.auth.User;
import com.tomato.auth.UserRepository;
import com.tomato.common.ApiException;
import com.tomato.common.Geo;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.rider.RiderLocations;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Race safety comes from database row locks, always taken in the order: order row, then rider row.
 * - order lock: one order can never get two riders
 * - rider lock: a rider can never go above capacity
 */
@Service
public class DispatchService {
    private static final List<OrderStatus> CARRYING = List.of(OrderStatus.READY, OrderStatus.PICKED_UP);

    private final OrderRepository orders;
    private final OfferRepository offers;
    private final UserRepository users;
    private final RiderLocations locations;
    private final long offerSeconds;
    private final double radiusKm;

    DispatchService(OrderRepository orders, OfferRepository offers, UserRepository users, RiderLocations locations,
                    @Value("${tomato.offer-seconds}") long offerSeconds, @Value("${tomato.radius-km}") double radiusKm) {
        this.orders = orders;
        this.offers = offers;
        this.users = users;
        this.locations = locations;
        this.offerSeconds = offerSeconds;
        this.radiusKm = radiusKm;
    }

    /** Offers a READY order to the nearest free rider. Safe to call many times. */
    @Transactional
    public void dispatch(Long orderId) {
        Order order = orders.lockById(orderId).orElse(null);
        if (order == null || order.status != OrderStatus.READY || order.riderId != null
                || offers.existsByOrderIdAndStatus(orderId, Offer.Status.PENDING)) {
            return;
        }
        // a rider who ignored this order is skipped for one more offer period
        Set<Long> skip = new HashSet<>(offers.findRecentlyOffered(orderId, Instant.now().minusSeconds(offerSeconds)));

        for (Long riderId : locations.nearest(new Geo(order.pickupLat, order.pickupLng), radiusKm)) {
            if (skip.contains(riderId)) continue;
            User rider = users.lockById(riderId).orElse(null);
            if (rider == null) continue;
            long load = orders.countByRiderIdAndStatusIn(riderId, CARRYING)
                    + offers.findOpen(riderId, Instant.now()).size();
            if (load >= rider.capacity) continue;

            Offer offer = new Offer();
            offer.orderId = orderId;
            offer.riderId = riderId;
            offer.expiresAt = Instant.now().plusSeconds(offerSeconds);
            offers.save(offer);
            return;
        }
    }

    /** Returns the order id. Calling it twice for the same offer is harmless. */
    @Transactional
    public Long accept(Long riderId, Long offerId) {
        Long orderId = offers.findOrderId(offerId, riderId).orElseThrow(() -> ApiException.notFound("Offer"));
        Order order = orders.lockById(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        User rider = users.lockById(riderId).orElseThrow(() -> ApiException.notFound("Rider"));
        Offer offer = offers.lockById(offerId).orElseThrow(() -> ApiException.notFound("Offer"));

        if (offer.status == Offer.Status.ACCEPTED) return orderId;
        if (offer.status != Offer.Status.PENDING || offer.expiresAt.isBefore(Instant.now())) {
            throw ApiException.conflict("OFFER_EXPIRED", "This offer is no longer open");
        }
        if (order.status != OrderStatus.READY || order.riderId != null) {
            throw ApiException.conflict("ORDER_UNAVAILABLE", "This order is no longer available");
        }
        if (orders.countByRiderIdAndStatusIn(riderId, CARRYING) >= rider.capacity) {
            throw ApiException.conflict("RIDER_FULL", "You are at capacity");
        }
        order.riderId = riderId;
        offer.status = Offer.Status.ACCEPTED;
        return orderId;
    }
}
