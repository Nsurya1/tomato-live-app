package com.tomato.live.payment;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HmacSignatureVerifierTest {

    private static final String SECRET = "whsec_aiopen_r2_test";
    private HmacSignatureVerifier verifier;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties(
                new AppProperties.Jwt("test-secret-key-must-be-at-least-32-bytes-long!!", 3600, 86400),
                new AppProperties.Payment(SECRET, 300),
                new AppProperties.Location(60, 5000, 60),
                new AppProperties.Dispatch(30, 5.0, 25.0, 50, 10, 5, 2000, 2000),
                new AppProperties.Tracking(25.0, 1800000, 15000),
                new AppProperties.Ai(true, "deterministic", "", "https://api.openai.com/v1", "gpt-4o-mini"),
                new AppProperties.Admin("", ""),
                new AppProperties.Eval(true)
        );
        verifier = new HmacSignatureVerifier(props);
    }

    @Test
    void acceptsValidSignature() {
        String body = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"123\",\"amount\":250}}";
        long now = Instant.now().getEpochSecond();
        String sig = HmacSignatureVerifier.computeHmacSha256Hex(SECRET, now + "." + body);

        long parsedTs = verifier.verifyAndExtractTimestamp("t=" + now + ",v1=" + sig, body);
        assertThat(parsedTs).isEqualTo(now);
    }

    @Test
    void rejectsForgedSignature() {
        String body = "{\"id\":\"evt_2\",\"type\":\"payment.succeeded\"}";
        long now = Instant.now().getEpochSecond();

        assertThatThrownBy(() -> verifier.verifyAndExtractTimestamp("t=" + now + ",v1=deadbeef", body))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Invalid webhook HMAC signature");
    }

    @Test
    void rejectsExpiredTimestampReplay() {
        String body = "{\"id\":\"evt_3\",\"type\":\"payment.succeeded\"}";
        long oldTs = Instant.now().getEpochSecond() - 600;
        String sig = HmacSignatureVerifier.computeHmacSha256Hex(SECRET, oldTs + "." + body);

        assertThatThrownBy(() -> verifier.verifyAndExtractTimestamp("t=" + oldTs + ",v1=" + sig, body))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("replay window");
    }

    @Test
    void rejectsMissingHeader() {
        assertThatThrownBy(() -> verifier.verifyAndExtractTimestamp(null, "{}"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Missing X-Signature");
    }
}
