package com.tomato.live.auth;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.ErrorCode;
import com.tomato.live.common.validation.GeoValidation;
import com.tomato.live.config.AppProperties;
import com.tomato.live.customer.CustomerEntity;
import com.tomato.live.customer.CustomerRepository;
import com.tomato.live.restaurant.RestaurantEntity;
import com.tomato.live.restaurant.RestaurantRepository;
import com.tomato.live.rider.RiderEntity;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.rider.RiderStatus;
import com.tomato.live.security.AuthenticatedUser;
import com.tomato.live.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final CustomerRepository customerRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AppProperties appProperties;

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            CustomerRepository customerRepository,
            RestaurantRepository restaurantRepository,
            RiderRepository riderRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            AppProperties appProperties
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.customerRepository = customerRepository;
        this.restaurantRepository = restaurantRepository;
        this.riderRepository = riderRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.appProperties = appProperties;
    }

    @Transactional
    public AuthDtos.AuthResponse register(AuthDtos.RegisterRequest request) {
        if (request.role() == Role.ADMIN) {
            throw ApiException.forbidden("ADMIN accounts cannot be self-registered");
        }
        if (userRepository.existsByEmailIgnoreCase(request.email())) {
            throw ApiException.conflict(ErrorCode.CONFLICT, "Email is already registered");
        }

        UserEntity user = new UserEntity();
        user.setEmail(request.email().trim().toLowerCase());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setFullName(request.fullName().trim());
        user.setPhone(request.phone());
        user.setRole(request.role());
        user.setActive(true);
        user = userRepository.save(user);

        UUID actorId = createActorProfile(user, request);
        return issueTokenPair(user, actorId);
    }

    @Transactional
    public AuthDtos.AuthResponse login(AuthDtos.LoginRequest request) {
        UserEntity user = userRepository.findByEmailIgnoreCase(request.email().trim())
                .orElseThrow(() -> ApiException.unauthorized("Invalid email or password"));

        if (!user.isActive() || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw ApiException.unauthorized("Invalid email or password");
        }

        UUID actorId = resolveActorId(user);
        return issueTokenPair(user, actorId);
    }

    @Transactional
    public AuthDtos.AuthResponse refresh(AuthDtos.RefreshRequest request) {
        String tokenHash = JwtService.sha256Hex(request.refreshToken());
        RefreshTokenEntity stored = refreshTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));

        if (stored.isRevoked() || stored.getExpiresAt().isBefore(Instant.now())) {
            throw ApiException.unauthorized("Refresh token is expired or revoked");
        }

        UserEntity user = stored.getUser();
        if (!user.isActive()) {
            throw ApiException.unauthorized("User account is inactive");
        }

        stored.setRevoked(true);
        refreshTokenRepository.save(stored);

        UUID actorId = resolveActorId(user);
        return issueTokenPair(user, actorId);
    }

    @Transactional(readOnly = true)
    public AuthDtos.UserProfileResponse getCurrentUser(AuthenticatedUser principal) {
        UserEntity user = userRepository.findById(principal.userId())
                .orElseThrow(() -> ApiException.unauthorized("User not found"));
        UUID actorId = resolveActorId(user);
        return toUserProfile(user, actorId);
    }

    public UUID resolveActorId(UserEntity user) {
        return switch (user.getRole()) {
            case CUSTOMER -> customerRepository.findByUserId(user.getId()).map(CustomerEntity::getId).orElse(null);
            case RESTAURANT -> restaurantRepository.findByUserId(user.getId()).map(RestaurantEntity::getId).orElse(null);
            case RIDER -> riderRepository.findByUserId(user.getId()).map(RiderEntity::getId).orElse(null);
            case ADMIN -> user.getId();
        };
    }

    public AuthDtos.AuthResponse issueTokenPair(UserEntity user, UUID actorId) {
        String accessToken = jwtService.generateAccessToken(user.getId(), actorId, user.getEmail(), user.getRole());
        String rawRefreshToken = UUID.randomUUID() + "." + UUID.randomUUID();

        RefreshTokenEntity refreshEntity = new RefreshTokenEntity();
        refreshEntity.setUser(user);
        refreshEntity.setTokenHash(JwtService.sha256Hex(rawRefreshToken));
        refreshEntity.setExpiresAt(Instant.now().plusSeconds(appProperties.jwt().refreshExpirationSeconds()));
        refreshTokenRepository.save(refreshEntity);

        return new AuthDtos.AuthResponse(
                accessToken,
                rawRefreshToken,
                "Bearer",
                jwtService.getAccessExpirationSeconds(),
                toUserProfile(user, actorId)
        );
    }

    private UUID createActorProfile(UserEntity user, AuthDtos.RegisterRequest req) {
        return switch (user.getRole()) {
            case CUSTOMER -> {
                if (req.defaultLat() != null && req.defaultLng() != null) {
                    GeoValidation.validateCoordinates(req.defaultLat(), req.defaultLng());
                }
                CustomerEntity customer = new CustomerEntity();
                customer.setUser(user);
                customer.setDefaultLat(req.defaultLat());
                customer.setDefaultLng(req.defaultLng());
                customer.setDefaultAddress(req.defaultAddress());
                yield customerRepository.save(customer).getId();
            }
            case RESTAURANT -> {
                double lat = req.lat() != null ? req.lat() : 28.6139;
                double lng = req.lng() != null ? req.lng() : 77.2090;
                GeoValidation.validateCoordinates(lat, lng);
                RestaurantEntity restaurant = new RestaurantEntity();
                restaurant.setUser(user);
                restaurant.setName(req.restaurantName() != null && !req.restaurantName().isBlank()
                        ? req.restaurantName().trim() : user.getFullName());
                restaurant.setLat(lat);
                restaurant.setLng(lng);
                restaurant.setAddress(req.address());
                restaurant.setAvgPrepTimeMinutes(req.avgPrepTimeMinutes() != null ? req.avgPrepTimeMinutes() : 15);
                restaurant.setOpen(true);
                yield restaurantRepository.save(restaurant).getId();
            }
            case RIDER -> {
                RiderEntity rider = new RiderEntity();
                rider.setUser(user);
                rider.setVehicleType(req.vehicleType() != null && !req.vehicleType().isBlank()
                        ? req.vehicleType().trim().toUpperCase() : "BIKE");
                rider.setCapacity(req.capacity() != null ? req.capacity() : 2);
                rider.setStatus(RiderStatus.OFFLINE);
                yield riderRepository.save(rider).getId();
            }
            case ADMIN -> user.getId();
        };
    }

    private AuthDtos.UserProfileResponse toUserProfile(UserEntity user, UUID actorId) {
        return new AuthDtos.UserProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getPhone(),
                user.getRole(),
                actorId
        );
    }
}
