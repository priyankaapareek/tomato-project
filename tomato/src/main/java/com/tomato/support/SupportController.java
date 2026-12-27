package com.tomato.support;

import com.tomato.auth.AuthUser;
import com.tomato.auth.Role;
import com.tomato.common.ApiException;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Limit;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/support")
public class SupportController {
    public record Ask(@NotBlank @Size(max = 500) String question, Long orderId) {}
    public record Delay(Long orderId, OrderStatus status, DelayReason reason) {}

    private final SupportService service;
    private final OrderRepository orders;

    SupportController(SupportService service, OrderRepository orders) {
        this.service = service;
        this.orders = orders;
    }

    @PostMapping("/ask")
    SupportService.Answer ask(@AuthenticationPrincipal AuthUser caller, @Valid @RequestBody Ask request) {
        caller.require(Role.CUSTOMER);
        Long orderId = request.orderId() != null ? request.orderId()
                : orders.findFirstByCustomerIdOrderByIdDesc(caller.id()).map(o -> o.id)
                        .orElseThrow(() -> ApiException.notFound("Order"));
        return service.ask(caller, orderId, request.question());
    }

    /** For the ops team: active orders that are late, and why. */
    @GetMapping("/delays")
    List<Delay> delays(@AuthenticationPrincipal AuthUser caller) {
        caller.require(Role.ADMIN);
        var active = List.of(OrderStatus.PLACED, OrderStatus.ACCEPTED, OrderStatus.READY, OrderStatus.PICKED_UP);
        Instant now = Instant.now();
        return orders.findByStatusIn(active, Limit.of(1000)).stream()
                .map((Order o) -> new Delay(o.id, o.status, DelayReason.of(o, now)))
                .filter(d -> d.reason() != DelayReason.ON_TIME)
                .toList();
    }
}
