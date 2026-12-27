package com.tomato.auth;

import jakarta.persistence.*;

/** One table for all four kinds of users. lat/lng = restaurant or customer address. */
@Entity
@Table(name = "users")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(unique = true, nullable = false)
    public String email;
    public String passwordHash;
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    public Role role;
    public int capacity;
    public double lat;
    public double lng;
}
