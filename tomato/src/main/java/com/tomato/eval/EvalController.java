package com.tomato.eval;

import com.tomato.auth.*;
import com.tomato.common.Geo;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;

/** Test hook. Exists only when EVAL_ENABLED=true. */
@RestController
@ConditionalOnProperty(name = "tomato.eval-enabled", havingValue = "true")
public class EvalController {
    public record Request(@Min(0) @Max(500) int riders, @Min(0) @Max(500) int restaurants,
                          @Min(0) @Max(500) int customers, @NotNull Geo near, Integer riderCapacity) {}
    public record Actor(Long id, String token, Integer capacity) {}

    private final UserRepository users;
    private final JwtService jwt;

    EvalController(UserRepository users, JwtService jwt) {
        this.users = users;
        this.jwt = jwt;
    }

    @PostMapping("/api/eval/actors")
    Map<String, List<?>> actors(@Valid @RequestBody Request r) {
        int capacity = r.riderCapacity() == null ? 1 : r.riderCapacity();
        return Map.of(
                "riders", create(r.riders(), Role.RIDER, capacity, r.near()),
                "restaurants", create(r.restaurants(), Role.RESTAURANT, 0, r.near()).stream().map(this::plain).toList(),
                "customers", create(r.customers(), Role.CUSTOMER, 0, r.near()).stream().map(this::plain).toList());
    }

    private Map<String, Object> plain(Actor a) {
        return Map.of("id", a.id(), "token", a.token());
    }

    private List<Actor> create(int count, Role role, int capacity, Geo near) {
        var random = ThreadLocalRandom.current();
        return IntStream.range(0, count).mapToObj(i -> {
            User user = new User();
            user.email = UUID.randomUUID() + "@eval.test";
            user.role = role;
            user.capacity = capacity;
            user.lat = near.lat() + random.nextDouble(-0.003, 0.003); // within about 300 m
            user.lng = near.lng() + random.nextDouble(-0.003, 0.003);
            users.save(user);
            return new Actor(user.id, jwt.create(user), capacity);
        }).toList();
    }
}
