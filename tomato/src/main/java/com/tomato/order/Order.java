package com.tomato.order;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "orders",
        uniqueConstraints = @UniqueConstraint(columnNames = {"customer_id", "idempotency_key"}),
        indexes = {@Index(columnList = "status"), @Index(columnList = "rider_id")})
public class Order {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(name = "customer_id")
    public Long customerId;
    public Long restaurantId;
    @Column(name = "rider_id")
    public Long riderId;
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    public OrderStatus status = OrderStatus.PLACED;
    @Column(precision = 12, scale = 2)
    public BigDecimal total;
    public boolean paid;
    public String razorpayOrderId;
    public double pickupLat, pickupLng, dropLat, dropLng;
    @Column(name = "idempotency_key", length = 100)
    public String idempotencyKey;
    public int requestHash;
    public Instant createdAt = Instant.now();
    public Instant acceptedAt, readyAt, pickedUpAt, deliveredAt;
}
