package com.ticketrush.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** Pure unit test: no Spring context, no Docker. */
class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-unit-test-secret-1234";
    private static final String OTHER_SECRET = "a-completely-different-secret-value-99";

    private final JwtConfig config = new JwtConfig();
    private final JwtProperties properties = new JwtProperties(SECRET, Duration.ofMinutes(60), "ticketrush");
    private final SecretKey key = config.jwtSecretKey(properties);
    private final JwtDecoder decoder = config.jwtDecoder(key, properties);

    private JwtService serviceWith(JwtEncoder encoder, Clock clock) {
        return new JwtService(encoder, properties, clock);
    }

    private static User user() {
        User user = new User("ada@example.com", "hash", "Ada", Instant.now());
        ReflectionTestUtils.setField(user, "id", 42L);
        return user;
    }

    @Test
    void issuedTokenCarriesUserIdEmailIssuerAndExpiry() {
        Clock clock = Clock.fixed(Instant.now(), ZoneOffset.UTC);
        TokenResponse token = serviceWith(config.jwtEncoder(key), clock).issueToken(user());

        Jwt jwt = decoder.decode(token.accessToken());

        assertThat(token.tokenType()).isEqualTo("Bearer");
        assertThat(token.expiresInSeconds()).isEqualTo(3600);
        assertThat(jwt.getSubject()).isEqualTo("42");
        assertThat(jwt.<String>getClaim("email")).isEqualTo("ada@example.com");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("ticketrush");
        assertThat(jwt.getExpiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(60)).truncatedTo(ChronoUnit.SECONDS));
    }

    @Test
    void expiredTokenIsRejected() {
        // Issued two hours ago with a one-hour lifetime, so it expired an hour ago.
        Clock twoHoursAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        String token = serviceWith(config.jwtEncoder(key), twoHoursAgo).issueToken(user()).accessToken();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        JwtProperties otherProps = new JwtProperties(OTHER_SECRET, Duration.ofMinutes(60), "ticketrush");
        JwtEncoder attackerEncoder = config.jwtEncoder(config.jwtSecretKey(otherProps));
        String forged = serviceWith(attackerEncoder, Clock.systemUTC()).issueToken(user()).accessToken();

        assertThatThrownBy(() -> decoder.decode(forged)).isInstanceOf(JwtException.class);
    }

    @Test
    void tokenFromAnotherIssuerIsRejected() {
        JwtProperties otherIssuer = new JwtProperties(SECRET, Duration.ofMinutes(60), "someone-else");
        String token = new JwtService(config.jwtEncoder(key), otherIssuer, Clock.systemUTC())
                .issueToken(user()).accessToken();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void secretShorterThan32BytesFailsFast() {
        JwtProperties weak = new JwtProperties("too-short", Duration.ofMinutes(60), "ticketrush");

        assertThatThrownBy(() -> config.jwtSecretKey(weak))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }
}
