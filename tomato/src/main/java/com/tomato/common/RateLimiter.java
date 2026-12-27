package com.tomato.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Duration;

/** Limits only login/register and AI support (brute force and cost). Location pings are not limited. */
@Configuration
public class RateLimiter implements WebMvcConfigurer, HandlerInterceptor {
    private final StringRedisTemplate redis;
    private final int limit;

    RateLimiter(StringRedisTemplate redis, @Value("${tomato.rate-limit-per-minute}") int limit) {
        this.redis = redis;
        this.limit = limit;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/auth/**", "/api/support/ask");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String key = "rate:" + request.getRemoteAddr() + ":" + System.currentTimeMillis() / 60_000;
        Long count = redis.opsForValue().increment(key);
        redis.expire(key, Duration.ofMinutes(2));
        if (count != null && count > limit) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests, retry later");
        }
        return true;
    }
}
