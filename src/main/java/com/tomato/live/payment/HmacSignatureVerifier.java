package com.tomato.live.payment;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.ErrorCode;
import com.tomato.live.config.AppProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

@Component
public class HmacSignatureVerifier {

    private static final String HMAC_ALGO = "HmacSHA256";
    private final String webhookSecret;
    private final long toleranceSeconds;

    public HmacSignatureVerifier(AppProperties appProperties) {
        this.webhookSecret = appProperties.payment().webhookSecret();
        this.toleranceSeconds = appProperties.payment().webhookToleranceSeconds();
    }

    public long verifyAndExtractTimestamp(String signatureHeader, String rawBody) {
        if (!StringUtils.hasText(signatureHeader)) {
            throw ApiException.unauthorized("Missing X-Signature header");
        }
        if (!StringUtils.hasText(webhookSecret)) {
            throw new IllegalStateException("PAYMENT_WEBHOOK_SECRET is not configured");
        }

        Long timestamp = null;
        String providedSignature = null;

        for (String part : signatureHeader.split(",")) {
            String trimmed = part.trim();
            int eq = trimmed.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = trimmed.substring(0, eq).trim();
            String value = trimmed.substring(eq + 1).trim();
            if ("t".equals(key)) {
                try {
                    timestamp = Long.parseLong(value);
                } catch (NumberFormatException ex) {
                    throw ApiException.badRequest(ErrorCode.INVALID_WEBHOOK_SIGNATURE, "Invalid signature timestamp");
                }
            } else if ("v1".equals(key)) {
                providedSignature = value.toLowerCase();
            }
        }

        if (timestamp == null || !StringUtils.hasText(providedSignature)) {
            throw ApiException.badRequest(
                    ErrorCode.INVALID_WEBHOOK_SIGNATURE,
                    "X-Signature must contain t=<unix_seconds>,v1=<hex_signature>"
            );
        }

        long nowEpochSeconds = Instant.now().getEpochSecond();
        if (Math.abs(nowEpochSeconds - timestamp) > toleranceSeconds) {
            throw ApiException.unauthorized("Webhook signature timestamp is outside the allowed replay window");
        }

        String signedPayload = timestamp + "." + rawBody;
        String expectedHex = computeHmacSha256Hex(webhookSecret, signedPayload);

        boolean valid = MessageDigest.isEqual(
                expectedHex.getBytes(StandardCharsets.UTF_8),
                providedSignature.getBytes(StandardCharsets.UTF_8)
        );
        if (!valid) {
            throw ApiException.badRequest(ErrorCode.INVALID_WEBHOOK_SIGNATURE, "Invalid webhook HMAC signature");
        }

        return timestamp;
    }

    public static String computeHmacSha256Hex(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGO);
            SecretKeySpec keySpec = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGO);
            mac.init(keySpec);
            byte[] rawHmac = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(rawHmac);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", e);
        }
    }
}
