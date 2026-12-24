package com.tomato.live.security;

import com.tomato.live.auth.Role;
import com.tomato.live.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class JwtServiceTest {

    private JwtService jwtService;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties(
                new AppProperties.Jwt("test-secret-key-must-be-at-least-32-bytes-long!!", 3600, 86400),
                new AppProperties.Payment("whsec_aiopen_r2_test", 300),
                new AppProperties.Location(60, 5000, 60),
                new AppProperties.Dispatch(30, 5.0, 25.0, 50, 10, 5, 2000, 2000),
                new AppProperties.Tracking(25.0, 1800000, 15000),
                new AppProperties.Ai(true, "deterministic", "", "https://api.openai.com/v1", "gpt-4o-mini"),
                new AppProperties.Admin("", ""),
                new AppProperties.Eval(true)
        );
        jwtService = new JwtService(props);
    }

    @Test
    void generatesAndValidatesJwtClaims() {
        UUID userId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();

        String token = jwtService.generateAccessToken(userId, actorId, "alice@tomato.test", Role.CUSTOMER);
        AuthenticatedUser parsed = jwtService.parseAndValidate(token);

        assertThat(parsed.userId()).isEqualTo(userId);
        assertThat(parsed.actorId()).isEqualTo(actorId);
        assertThat(parsed.email()).isEqualTo("alice@tomato.test");
        assertThat(parsed.role()).isEqualTo(Role.CUSTOMER);
        assertThat(jwtService.isValid(token)).isTrue();
    }

    @Test
    void rejectsTamperedToken() {
        String token = jwtService.generateAccessToken(UUID.randomUUID(), UUID.randomUUID(), "bob@tomato.test", Role.RIDER);
        assertThat(jwtService.isValid(token + "tampered")).isFalse();
    }
}
