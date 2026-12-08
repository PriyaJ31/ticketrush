package com.ticketrush.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Spends one token per request of a logged-in user, before the controller runs. Spring Security has already
 * verified the JWT by now, so the user id cannot be faked to drain someone else's bucket.
 * Anonymous requests are not limited here: the design calls for per-user limits.
 */
public class RateLimitInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(RateLimitInterceptor.class);

    private final RateLimiter rateLimiter;

    private final AppMetrics metrics;

    public RateLimitInterceptor(RateLimiter rateLimiter, AppMetrics metrics) {
        this.rateLimiter = rateLimiter;
        this.metrics = metrics;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken) {
            // The token subject is the user id.
            RateLimiter.Decision decision = rateLimiter.tryConsume(authentication.getName());
            if (!decision.allowed()) {
                metrics.rateLimited();
                log.debug("Rate limited userId={} path={}", authentication.getName(), request.getRequestURI());
                throw new TooManyRequestsException(decision.retryAfter());
            }
        }
        return true;
    }
}
