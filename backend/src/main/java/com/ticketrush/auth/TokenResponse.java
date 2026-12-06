package com.ticketrush.auth;

public record TokenResponse(String accessToken, String tokenType, long expiresInSeconds) {
}
