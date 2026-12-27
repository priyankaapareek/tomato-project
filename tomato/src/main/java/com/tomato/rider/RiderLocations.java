package com.tomato.rider;

import com.tomato.common.Geo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.data.redis.domain.geo.Metrics;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * Live positions are kept only in Redis (never MySQL):
 * riders:geo  = GEO set with the positions
 * riders:seen = sorted set with the time of the last ping
 */
@Component
public class RiderLocations {
    private static final String GEO = "riders:geo";
    private static final String SEEN = "riders:seen";

    private final StringRedisTemplate redis;
    private final long offlineMillis;

    RiderLocations(StringRedisTemplate redis, @Value("${tomato.offline-seconds}") long offlineSeconds) {
        this.redis = redis;
        this.offlineMillis = offlineSeconds * 1000;
    }

    public void update(Long riderId, Geo at) {
        redis.opsForGeo().add(GEO, new Point(at.lng(), at.lat()), riderId.toString());
        redis.opsForZSet().add(SEEN, riderId.toString(), System.currentTimeMillis());
    }

    public boolean isOnline(Long riderId) {
        Double seen = redis.opsForZSet().score(SEEN, riderId.toString());
        return seen != null && seen >= System.currentTimeMillis() - offlineMillis;
    }

    /** Last position, or null if the rider is offline. */
    public Geo find(Long riderId) {
        if (!isOnline(riderId)) return null;
        List<Point> points = redis.opsForGeo().position(GEO, riderId.toString());
        if (points == null || points.isEmpty() || points.getFirst() == null) return null;
        return new Geo(points.getFirst().getY(), points.getFirst().getX());
    }

    /** Online riders within the radius, nearest first. */
    public List<Long> nearest(Geo from, double radiusKm) {
        var results = redis.opsForGeo().search(GEO,
                GeoReference.fromCoordinate(from.lng(), from.lat()),
                new Distance(radiusKm, Metrics.KILOMETERS),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs().sortAscending().limit(50));
        if (results == null) return List.of();
        return results.getContent().stream()
                .map(r -> Long.valueOf(r.getContent().getName()))
                .filter(this::isOnline)
                .toList();
    }

    @Scheduled(fixedDelay = 5000)
    void removeSilentRiders() {
        Set<String> silent = redis.opsForZSet().rangeByScore(SEEN, 0, System.currentTimeMillis() - offlineMillis);
        if (silent == null || silent.isEmpty()) return;
        Object[] ids = silent.toArray();
        redis.opsForZSet().remove(GEO, ids);
        redis.opsForZSet().remove(SEEN, ids);
    }
}
