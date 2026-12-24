package com.tomato.live.common.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

@Schema(description = "Standardized API error payload")
public record ApiErrorResponse(
        @Schema(example = "2026-12-21T10:30:00Z")
        Instant timestamp,
        @Schema(example = "400")
        int status,
        @Schema(example = "VALIDATION_ERROR")
        String error,
        @Schema(example = "Invalid request")
        String message,
        @Schema(example = "/api/orders")
        String path,
        @Schema(description = "Optional field or violation details")
        List<String> details
) {
    public static ApiErrorResponse of(int status, String error, String message, String path, List<String> details) {
        return new ApiErrorResponse(
                Instant.now(),
                status,
                error,
                message,
                path,
                details == null ? List.of() : List.copyOf(details)
        );
    }
}
