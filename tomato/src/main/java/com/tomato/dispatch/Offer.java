package com.tomato.dispatch;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "offers", indexes = {@Index(columnList = "order_id"), @Index(columnList = "rider_id, status"),
        @Index(columnList = "status, expires_at")})
public class Offer {
    public enum Status { PENDING, ACCEPTED, EXPIRED, CANCELLED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(name = "order_id")
    public Long orderId;
    @Column(name = "rider_id")
    public Long riderId;
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    public Status status = Status.PENDING;
    @Column(name = "expires_at")
    public Instant expiresAt;
}
