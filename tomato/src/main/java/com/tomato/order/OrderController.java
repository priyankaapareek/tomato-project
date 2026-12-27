package com.tomato.order;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.tomato.auth.AuthUser;
import com.tomato.common.Geo;
import com.tomato.dispatch.DispatchQueue;
import com.tomato.tracking.TrackingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    public record Item(String name, @NotNull @Positive BigDecimal price, @Positive @JsonAlias("qty") Integer quantity) {}
    public record CreateOrder(@NotNull @JsonAlias("restaurantId") Long restaurantId, List<@Valid Item> items,
                              BigDecimal total, Geo location) {}
    public record ChangeStatus(@NotNull OrderStatus status) {}
    public record View(Long id, OrderStatus status, BigDecimal total, boolean paid, Long customerId,
                       Long restaurantId, Long riderId, String razorpayOrderId) {
        static View of(Order o) {
            return new View(o.id, o.status, o.total, o.paid, o.customerId, o.restaurantId, o.riderId, o.razorpayOrderId);
        }
    }

    private final OrderService service;
    private final DispatchQueue queue;
    private final TrackingService tracking;

    OrderController(OrderService service, DispatchQueue queue, TrackingService tracking) {
        this.service = service;
        this.queue = queue;
        this.tracking = tracking;
    }

    @PostMapping
    ResponseEntity<View> create(@AuthenticationPrincipal AuthUser caller,
                                @RequestHeader("Idempotency-Key") String key,
                                @Valid @RequestBody CreateOrder request) {
        var result = service.create(caller, key, request);
        View view = View.of(result.order());
        return result.created()
                ? ResponseEntity.created(URI.create("/api/orders/" + view.id())).body(view)
                : ResponseEntity.ok(view);
    }

    @GetMapping("/{id}")
    View get(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return View.of(service.get(caller, id));
    }

    @PostMapping("/{id}/status")
    View changeStatus(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id,
                      @Valid @RequestBody ChangeStatus request) {
        Order order = service.changeStatus(caller, id, request.status());
        // the transaction is committed here, so the worker and subscribers see the new status
        if (order.status == OrderStatus.READY) queue.add(order.id);
        tracking.publish(order.id);
        return View.of(order);
    }

    @GetMapping(value = "/{id}/track", produces = "text/event-stream")
    SseEmitter track(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        service.get(caller, id);
        return tracking.subscribe(id);
    }
}
