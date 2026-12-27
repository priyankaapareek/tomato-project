package com.tomato.rider;

import com.tomato.auth.AuthUser;
import com.tomato.common.Geo;
import com.tomato.dispatch.DispatchService;
import com.tomato.dispatch.OfferRepository;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.tracking.TrackingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/riders/{id}")
public class RiderController {
    public record Location(@NotNull @DecimalMin("-85") @DecimalMax("85") Double lat,
                           @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {}
    public record OfferView(Long offerId, Long orderId) {}

    private final RiderLocations locations;
    private final OfferRepository offers;
    private final OrderRepository orders;
    private final DispatchService dispatch;
    private final TrackingService tracking;

    RiderController(RiderLocations locations, OfferRepository offers, OrderRepository orders,
                    DispatchService dispatch, TrackingService tracking) {
        this.locations = locations;
        this.offers = offers;
        this.orders = orders;
        this.dispatch = dispatch;
        this.tracking = tracking;
    }

    @PostMapping("/location")
    Map<String, Boolean> location(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id,
                                  @Valid @RequestBody Location at) {
        caller.requireSelf(id);
        locations.update(id, new Geo(at.lat(), at.lng()));
        if (tracking.hasSubscribers()) {
            orders.findByRiderIdAndStatusIn(id, List.of(OrderStatus.READY, OrderStatus.PICKED_UP))
                    .forEach(o -> tracking.publish(o.id));
        }
        return Map.of("ok", true);
    }

    @GetMapping("/offers")
    Map<String, List<OfferView>> offers(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        caller.requireSelf(id);
        return Map.of("offers", offers.findOpen(id, Instant.now()).stream()
                .map(o -> new OfferView(o.id, o.orderId))
                .toList());
    }

    @PostMapping("/offers/{offerId}/accept")
    Map<String, Object> accept(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id,
                               @PathVariable Long offerId) {
        caller.requireSelf(id);
        Long orderId = dispatch.accept(id, offerId);
        tracking.publish(orderId);
        return Map.of("offer_id", offerId, "order_id", orderId, "status", "ACCEPTED");
    }
}
