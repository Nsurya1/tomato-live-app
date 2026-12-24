package com.tomato.live.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(min = 8, max = 128) String password,
            @NotBlank String fullName,
            String phone,
            @NotNull Role role,
            Double defaultLat,
            Double defaultLng,
            String defaultAddress,
            String restaurantName,
            Double lat,
            Double lng,
            String address,
            @Min(1) Integer avgPrepTimeMinutes,
            String vehicleType,
            @Min(1) Integer capacity
    ) {
    }

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password
    ) {
    }

    public record RefreshRequest(
            @NotBlank @JsonProperty("refreshToken") String refreshToken
    ) {
    }

    public record UserProfileResponse(
            UUID id,
            String email,
            String fullName,
            String phone,
            Role role,
            UUID actorId
    ) {
    }

    public record AuthResponse(
            String accessToken,
            String refreshToken,
            String tokenType,
            long expiresIn,
            UserProfileResponse user
    ) {
    }
}
