package com.ticketrush.auth;

import org.springframework.security.oauth2.jwt.Jwt;

/** Reads the signed-in user's id from a verified token (the subject claim). */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static Long id(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }
}
