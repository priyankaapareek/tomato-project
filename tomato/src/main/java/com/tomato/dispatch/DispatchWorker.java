package com.tomato.dispatch;

import com.tomato.order.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Background worker: dispatching never happens inside an HTTP request. */
@Component
public class DispatchWorker {
    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);

    private final DispatchQueue queue;
    private final DispatchService service;
    private final OfferRepository offers;
    private final OrderRepository orders;

    DispatchWorker(DispatchQueue queue, DispatchService service, OfferRepository offers, OrderRepository orders) {
        this.queue = queue;
        this.service = service;
        this.offers = offers;
        this.orders = orders;
    }

    @Scheduled(fixedDelay = 200)
    void consume() {
        Long orderId;
        while ((orderId = queue.poll()) != null) {
            try {
                service.dispatch(orderId);
            } catch (RuntimeException e) {
                log.warn("Dispatch of order {} failed, will retry: {}", orderId, e.getMessage());
            }
        }
    }

    /**
     * Expires unanswered offers and re-queues orders still waiting (no rider nearby, offer expired,
     * or a message lost in a crash). MySQL is the source of truth, the queue is only the fast path.
     */
    @Scheduled(fixedDelay = 1000)
    void retry() {
        offers.expire(Instant.now());
        orders.findWaitingForRider(Limit.of(500)).forEach(queue::add);
    }
}
