package com.ticketrush.auth;

import java.time.Instant;

public record UserResponse(Long id, String email, String fullName, Instant createdAt) {

    static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getEmail(), user.getFullName(), user.getCreatedAt());
    }
}
