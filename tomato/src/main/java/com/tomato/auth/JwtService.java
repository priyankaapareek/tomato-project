package com.tomato.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

@Service
public class JwtService {
    private final SecretKey key;

    JwtService(@Value("${tomato.jwt-secret}") String secret) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public String create(User user) {
        return Jwts.builder()
                .subject(user.id.toString())
                .claim("role", user.role.name())
                .expiration(Date.from(Instant.now().plus(Duration.ofHours(24))))
                .signWith(key)
                .compact();
    }

    /** Throws if the token is forged or expired. */
    public AuthUser parse(String token) {
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        return new AuthUser(Long.valueOf(claims.getSubject()), Role.valueOf(claims.get("role", String.class)));
    }
}
