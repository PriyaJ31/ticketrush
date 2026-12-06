package com.ticketrush.auth;

import com.ticketrush.common.ConflictException;
import com.ticketrush.common.NotFoundException;
import com.ticketrush.common.UnauthorizedException;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final Clock clock;
    // Compared against when the email is unknown, so "no such user" takes as long as "wrong password".
    private final String dummyHash;

    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder,
                       JwtService jwtService, Clock clock) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("not-a-real-password");
    }

    public UserResponse register(RegisterRequest request) {
        String email = normalize(request.email());
        if (userRepository.existsByEmail(email)) {
            throw emailTaken();
        }
        User user = new User(email, passwordEncoder.encode(request.password()),
                request.fullName().trim(), Instant.now(clock));
        try {
            // saveAndFlush so a unique-constraint violation surfaces here, not later at commit time.
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // Two requests passed the existsByEmail check at once; the database constraint decided.
            throw emailTaken();
        }
        log.info("Registered user id={}", user.getId());
        return UserResponse.from(user);
    }

    public TokenResponse login(LoginRequest request) {
        User user = userRepository.findByEmail(normalize(request.email())).orElse(null);
        String hash = user != null ? user.getPasswordHash() : dummyHash;
        boolean passwordMatches = passwordEncoder.matches(request.password(), hash);
        if (user == null || !passwordMatches) {
            log.warn("Failed login attempt");
            throw new UnauthorizedException("Invalid email or password");
        }
        return jwtService.issueToken(user);
    }

    public UserResponse getUser(Long id) {
        return userRepository.findById(id)
                .map(UserResponse::from)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static ConflictException emailTaken() {
        return new ConflictException("Email is already registered");
    }
}
