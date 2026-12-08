package com.ticketrush.common;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class RateLimitConfig implements WebMvcConfigurer {

    private final RateLimiter rateLimiter;
    private final RateLimitProperties properties;

    private final AppMetrics metrics;

    public RateLimitConfig(RateLimiter rateLimiter, RateLimitProperties properties, AppMetrics metrics) {
        this.metrics = metrics;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if (properties.enabled()) {
            registry.addInterceptor(new RateLimitInterceptor(rateLimiter, metrics)).addPathPatterns("/api/**");
        }
    }
}
