package com.tomato.live.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Jwt jwt,
        Payment payment,
        Location location,
        Dispatch dispatch,
        Tracking tracking,
        Ai ai,
        Admin admin,
        Eval eval
) {
    public record Jwt(
            String secret,
            long accessExpirationSeconds,
            long refreshExpirationSeconds
    ) {
    }

    public record Payment(
            String webhookSecret,
            long webhookToleranceSeconds
    ) {
    }

    public record Location(
            long offlineThresholdSeconds,
            long offlineSweepIntervalMs,
            long historySampleIntervalSeconds
    ) {
    }

    public record Dispatch(
            long offerTimeoutSeconds,
            double searchRadiusKm,
            double maxRadiusKm,
            int maxCandidates,
            int maxRetries,
            long retryDelaySeconds,
            long offerSweepIntervalMs,
            long outboxPollIntervalMs
    ) {
    }

    public record Tracking(
            double defaultSpeedKmph,
            long sseTimeoutMs,
            long heartbeatIntervalMs
    ) {
    }

    public record Ai(
            boolean enabled,
            String provider,
            String apiKey,
            String baseUrl,
            String model
    ) {
    }

    public record Admin(
            String bootstrapEmail,
            String bootstrapPassword
    ) {
    }

    public record Eval(
            boolean enabled
    ) {
    }
}
