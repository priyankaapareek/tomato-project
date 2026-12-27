package com.tomato.order;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> lockById(Long id);

    Optional<Order> findByCustomerIdAndIdempotencyKey(Long customerId, String idempotencyKey);

    Optional<Order> findFirstByCustomerIdOrderByIdDesc(Long customerId);

    List<Order> findByRiderIdAndStatusIn(Long riderId, List<OrderStatus> statuses);

    long countByRiderIdAndStatusIn(Long riderId, List<OrderStatus> statuses);

    List<Order> findByStatusIn(List<OrderStatus> statuses, Limit limit);

    /** READY orders that have no rider and no open offer: they still need dispatching. */
    @Query("""
            select o.id from Order o where o.status = 'READY' and o.riderId is null
            and not exists (select 1 from Offer f where f.orderId = o.id and f.status = 'PENDING')
            order by o.readyAt""")
    List<Long> findWaitingForRider(Limit limit);
}
