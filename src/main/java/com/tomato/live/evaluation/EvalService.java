package com.tomato.live.evaluation;

import com.tomato.live.auth.Role;
import com.tomato.live.auth.UserEntity;
import com.tomato.live.auth.UserRepository;
import com.tomato.live.common.validation.GeoValidation;
import com.tomato.live.customer.CustomerEntity;
import com.tomato.live.customer.CustomerRepository;
import com.tomato.live.location.RiderLocationService;
import com.tomato.live.restaurant.MenuItemEntity;
import com.tomato.live.restaurant.MenuItemRepository;
import com.tomato.live.restaurant.RestaurantEntity;
import com.tomato.live.restaurant.RestaurantRepository;
import com.tomato.live.rider.RiderEntity;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.rider.RiderStatus;
import com.tomato.live.security.JwtService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

@Service
@ConditionalOnProperty(name = "app.eval.enabled", havingValue = "true")
public class EvalService {

    private final UserRepository userRepository;
    private final RiderRepository riderRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final CustomerRepository customerRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RiderLocationService locationService;

    public EvalService(
            UserRepository userRepository,
            RiderRepository riderRepository,
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository,
            CustomerRepository customerRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            RiderLocationService locationService
    ) {
        this.userRepository = userRepository;
        this.riderRepository = riderRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.customerRepository = customerRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.locationService = locationService;
    }

    @Transactional
    public EvalDtos.CreateActorsResponse createActors(EvalDtos.CreateActorsRequest request) {
        double baseLat = request.near().lat();
        double baseLng = request.near().lng();
        GeoValidation.validateCoordinates(baseLat, baseLng);

        int capacity = request.riderCapacity() != null ? request.riderCapacity() : 2;
        String batchTag = UUID.randomUUID().toString().substring(0, 8);
        String defaultHash = passwordEncoder.encode("EvalPass123!");
        Random rng = new Random();

        List<EvalDtos.RiderActor> riderActors = new ArrayList<>(request.riders());
        for (int i = 0; i < request.riders(); i++) {
            double lat = baseLat + (rng.nextDouble() - 0.5) * 0.03;
            double lng = baseLng + (rng.nextDouble() - 0.5) * 0.03;

            UserEntity user = createUser("rider-" + batchTag + "-" + i + "@eval.local",
                    "Eval Rider " + i, Role.RIDER, defaultHash);

            RiderEntity rider = new RiderEntity();
            rider.setUser(user);
            rider.setVehicleType("BIKE");
            rider.setCapacity(capacity);
            rider.setActiveOrderCount(0);
            rider.setStatus(RiderStatus.ONLINE);
            rider.setLastLat(lat);
            rider.setLastLng(lng);
            rider.setLastSeenAt(Instant.now());
            rider = riderRepository.save(rider);

            locationService.seedRiderLocation(rider.getId(), lat, lng);
            String token = jwtService.generateAccessToken(user.getId(), rider.getId(), user.getEmail(), Role.RIDER);
            riderActors.add(new EvalDtos.RiderActor(rider.getId(), token, rider.getCapacity()));
        }

        List<EvalDtos.BasicActor> restaurantActors = new ArrayList<>(request.restaurants());
        for (int i = 0; i < request.restaurants(); i++) {
            double lat = baseLat + (rng.nextDouble() - 0.5) * 0.02;
            double lng = baseLng + (rng.nextDouble() - 0.5) * 0.02;

            UserEntity user = createUser("restaurant-" + batchTag + "-" + i + "@eval.local",
                    "Eval Restaurant " + i, Role.RESTAURANT, defaultHash);

            RestaurantEntity restaurant = new RestaurantEntity();
            restaurant.setUser(user);
            restaurant.setName("Tomato Eval Kitchen " + i);
            restaurant.setLat(lat);
            restaurant.setLng(lng);
            restaurant.setAddress("Sector " + (i + 1) + ", Metro City");
            restaurant.setOpen(true);
            restaurant.setAvgPrepTimeMinutes(10);
            restaurant = restaurantRepository.save(restaurant);

            seedMenuItem(restaurant, "Signature Thali", "House combo meal", new BigDecimal("250.00"));
            seedMenuItem(restaurant, "Classic Bowl", "Chef special rice bowl", new BigDecimal("150.00"));
            seedMenuItem(restaurant, "Fresh Beverage", "Chilled beverage", new BigDecimal("100.00"));

            String token = jwtService.generateAccessToken(user.getId(), restaurant.getId(), user.getEmail(), Role.RESTAURANT);
            restaurantActors.add(new EvalDtos.BasicActor(restaurant.getId(), token));
        }

        List<EvalDtos.BasicActor> customerActors = new ArrayList<>(request.customers());
        for (int i = 0; i < request.customers(); i++) {
            double lat = baseLat + (rng.nextDouble() - 0.5) * 0.03;
            double lng = baseLng + (rng.nextDouble() - 0.5) * 0.03;

            UserEntity user = createUser("customer-" + batchTag + "-" + i + "@eval.local",
                    "Eval Customer " + i, Role.CUSTOMER, defaultHash);

            CustomerEntity customer = new CustomerEntity();
            customer.setUser(user);
            customer.setDefaultLat(lat);
            customer.setDefaultLng(lng);
            customer.setDefaultAddress("Eval Address " + i);
            customer = customerRepository.save(customer);

            String token = jwtService.generateAccessToken(user.getId(), customer.getId(), user.getEmail(), Role.CUSTOMER);
            customerActors.add(new EvalDtos.BasicActor(customer.getId(), token));
        }

        return new EvalDtos.CreateActorsResponse(riderActors, restaurantActors, customerActors);
    }

    private UserEntity createUser(String email, String fullName, Role role, String passwordHash) {
        UserEntity user = new UserEntity();
        user.setEmail(email);
        user.setFullName(fullName);
        user.setRole(role);
        user.setPasswordHash(passwordHash);
        user.setActive(true);
        return userRepository.save(user);
    }

    private void seedMenuItem(RestaurantEntity restaurant, String name, String desc, BigDecimal price) {
        MenuItemEntity item = new MenuItemEntity();
        item.setRestaurant(restaurant);
        item.setName(name);
        item.setDescription(desc);
        item.setPrice(price);
        item.setAvailable(true);
        menuItemRepository.save(item);
    }
}
