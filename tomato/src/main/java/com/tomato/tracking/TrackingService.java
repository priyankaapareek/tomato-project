package com.tomato.tracking;

import com.tomato.common.Geo;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.rider.RiderLocations;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Server-Sent Events: pushes status, rider position and ETA to whoever is watching an order. */
@Service
public class TrackingService {
    public record Update(Long orderId, OrderStatus status, Long riderId, Geo riderLocation, Long etaSeconds) {}

    private static final double METRES_PER_SECOND = 5; // about 18 km/h in city traffic
    private static final long PREP_SECONDS = 15 * 60;

    private final OrderRepository orders;
    private final RiderLocations locations;
    private final Map<Long, List<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    TrackingService(OrderRepository orders, RiderLocations locations) {
        this.orders = orders;
        this.locations = locations;
    }

    public SseEmitter subscribe(Long orderId) {
        SseEmitter emitter = new SseEmitter(30 * 60_000L);
        Runnable remove = () -> subscribers.computeIfPresent(orderId, (id, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;
        });
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        subscribers.computeIfAbsent(orderId, id -> new CopyOnWriteArrayList<>()).add(emitter);
        publish(orderId); // send the current state at once
        return emitter;
    }

    public boolean hasSubscribers() {
        return !subscribers.isEmpty();
    }

    public void publish(Long orderId) {
        List<SseEmitter> list = subscribers.get(orderId);
        if (list == null) return;
        Order order = orders.findById(orderId).orElse(null);
        if (order == null) return;
        Update update = snapshot(order);
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name("update").data(update));
                if (order.status.isFinal()) emitter.complete();
            } catch (IOException | IllegalStateException gone) {
                list.remove(emitter);
            }
        }
    }

    /** Refreshes the ETA and keeps the connection alive. */
    @Scheduled(fixedDelay = 3000)
    void heartbeat() {
        subscribers.keySet().forEach(this::publish);
    }

    public Update snapshot(Order order) {
        Geo rider = order.riderId == null || order.status.isFinal() ? null : locations.find(order.riderId);
        return new Update(order.id, order.status, order.riderId, rider, eta(order, rider));
    }

    private Long eta(Order order, Geo rider) {
        if (order.status.isFinal()) return null;
        Geo pickup = new Geo(order.pickupLat, order.pickupLng);
        Geo drop = new Geo(order.dropLat, order.dropLng);
        if (order.status == OrderStatus.PICKED_UP) {
            return seconds((rider == null ? pickup : rider).metresTo(drop));
        }
        long wait = order.status == OrderStatus.READY ? 0 : PREP_SECONDS;
        long toPickup = rider == null ? 0 : seconds(rider.metresTo(pickup));
        return Math.max(wait, toPickup) + seconds(pickup.metresTo(drop));
    }

    private long seconds(double metres) {
        return Math.round(metres / METRES_PER_SECOND);
    }
}
