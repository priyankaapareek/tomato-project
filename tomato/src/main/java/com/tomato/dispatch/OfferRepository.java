package com.tomato.dispatch;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface OfferRepository extends JpaRepository<Offer, Long> {

    @Query("select o.orderId from Offer o where o.id = :id and o.riderId = :riderId")
    Optional<Long> findOrderId(Long id, Long riderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Offer o where o.id = :id")
    Optional<Offer> lockById(Long id);

    @Query("select o from Offer o where o.riderId = :riderId and o.status = 'PENDING' and o.expiresAt > :now")
    List<Offer> findOpen(Long riderId, Instant now);

    boolean existsByOrderIdAndStatus(Long orderId, Offer.Status status);

    /** Riders who were offered this order recently, so we move on to someone else. */
    @Query("select o.riderId from Offer o where o.orderId = :orderId and o.expiresAt > :since")
    List<Long> findRecentlyOffered(Long orderId, Instant since);

    @Transactional
    @Modifying
    @Query("update Offer o set o.status = 'EXPIRED' where o.status = 'PENDING' and o.expiresAt <= :now")
    int expire(Instant now);

    @Transactional
    @Modifying
    @Query("update Offer o set o.status = 'CANCELLED' where o.orderId = :orderId and o.status = 'PENDING'")
    int cancelPending(Long orderId);
}
