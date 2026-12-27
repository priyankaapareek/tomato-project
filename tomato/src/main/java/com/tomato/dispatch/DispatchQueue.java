package com.tomato.dispatch;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** A Redis list used as the queue between the HTTP API and the worker. */
@Component
public class DispatchQueue {
    private static final String KEY = "dispatch:queue";
    private final StringRedisTemplate redis;

    DispatchQueue(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void add(Long orderId) {
        redis.opsForList().leftPush(KEY, orderId.toString());
    }

    public Long poll() {
        String id = redis.opsForList().rightPop(KEY);
        return id == null ? null : Long.valueOf(id);
    }
}
