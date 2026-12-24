package com.tomato.live.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.dispatch.AssignmentStatus;
import com.tomato.live.dispatch.OfferStatus;
import com.tomato.live.dispatch.RiderAssignmentRepository;
import com.tomato.live.dispatch.RiderOfferEntity;
import com.tomato.live.dispatch.RiderOfferRepository;
import com.tomato.live.order.OrderEntity;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.payment.HmacSignatureVerifier;
import com.tomato.live.rider.RiderEntity;
import com.tomato.live.rider.RiderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.eval.enabled=true",
        "app.payment.webhook-secret=whsec_aiopen_r2_test",
        "app.dispatch.offer-timeout-seconds=5",
        "app.dispatch.offer-sweep-interval-ms=500",
        "app.dispatch.outbox-poll-interval-ms=500"
})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class TomatoLiveIntegrationTest {

    private static final String WEBHOOK_SECRET = "whsec_aiopen_r2_test";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("tomato_live")
            .withUsername("tomato")
            .withPassword("tomato");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Container
    static final RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:3.13-alpine");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.rabbitmq.host", RABBITMQ::getHost);
        registry.add("spring.rabbitmq.port", RABBITMQ::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBITMQ::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBITMQ::getAdminPassword);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private RiderRepository riderRepository;

    @Autowired
    private RiderOfferRepository offerRepository;

    @Autowired
    private RiderAssignmentRepository assignmentRepository;

    @Test
    void endToEndOrderPaymentDispatchAndConcurrencySafety() throws Exception {
        // 1. Seed actors via /api/eval/actors exact contract
        String actorsReq = """
                {
                  "riders": 3,
                  "restaurants": 1,
                  "customers": 2,
                  "near": { "lat": 28.6139, "lng": 77.2090 },
                  "rider_capacity": 1
                }
                """;
        MvcResult actorsRes = mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(actorsReq))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.riders.length()").value(3))
                .andExpect(jsonPath("$.riders[0].capacity").value(1))
                .andExpect(jsonPath("$.restaurants.length()").value(1))
                .andExpect(jsonPath("$.customers.length()").value(2))
                .andReturn();

        JsonNode actors = objectMapper.readTree(actorsRes.getResponse().getContentAsString());
        String riderId = actors.get("riders").get(0).get("id").asText();
        String riderToken = actors.get("riders").get(0).get("token").asText();
        String restaurantId = actors.get("restaurants").get(0).get("id").asText();
        String restaurantToken = actors.get("restaurants").get(0).get("token").asText();
        String customerAToken = actors.get("customers").get(0).get("token").asText();
        String customerBToken = actors.get("customers").get(1).get("token").asText();

        // 2. Fetch server-priced menu item
        MvcResult menuRes = mockMvc.perform(get("/api/restaurants/" + restaurantId + "/menu"))
                .andExpect(status().isOk())
                .andReturn();
        String menuItemId = objectMapper.readTree(menuRes.getResponse().getContentAsString())
                .get(0).get("id").asText();

        // 3. Create order with Idempotency-Key (duplicate returns exact same order ID)
        String orderBody = """
                {
                  "restaurantId": "%s",
                  "items": [{ "menuItemId": "%s", "quantity": 1 }],
                  "deliveryLat": 28.6200,
                  "deliveryLng": 77.2150,
                  "deliveryAddress": "Connaught Place",
                  "total": 1
                }
                """.formatted(restaurantId, menuItemId);

        MvcResult orderRes1 = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + customerAToken)
                        .header("Idempotency-Key", "idem-test-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.total").value(250))
                .andReturn();
        String orderId = objectMapper.readTree(orderRes1.getResponse().getContentAsString()).get("id").asText();

        MvcResult orderRes2 = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + customerAToken)
                        .header("Idempotency-Key", "idem-test-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isCreated())
                .andReturn();
        assertThat(objectMapper.readTree(orderRes2.getResponse().getContentAsString()).get("id").asText())
                .isEqualTo(orderId);

        // 4. Customer isolation check
        mockMvc.perform(get("/api/orders/" + orderId)
                        .header("Authorization", "Bearer " + customerBToken))
                .andExpect(status().isForbidden());

        // 5. Block direct PLACED -> ACCEPTED without payment webhook
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restaurantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isConflict());

        // 6. Reject forged webhook signature
        String badWebhook = "{\"id\":\"evt_bad\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\""
                + orderId + "\",\"amount\":250}}";
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + Instant.now().getEpochSecond() + ",v1=0000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badWebhook))
                .andExpect(status().isBadRequest());

        // 7. Reject mismatched payment amount
        String wrongAmtBody = "{\"id\":\"evt_amt\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\""
                + orderId + "\",\"amount\":99}}";
        long ts = Instant.now().getEpochSecond();
        String wrongAmtSig = HmacSignatureVerifier.computeHmacSha256Hex(WEBHOOK_SECRET, ts + "." + wrongAmtBody);
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + ts + ",v1=" + wrongAmtSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongAmtBody))
                .andExpect(status().isBadRequest());

        // 8. Accept valid payment webhook -> order ACCEPTED
        String validBody = "{\"id\":\"evt_ok_1\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\""
                + orderId + "\",\"amount\":250}}";
        String validSig = HmacSignatureVerifier.computeHmacSha256Hex(WEBHOOK_SECRET, ts + "." + validBody);
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + ts + ",v1=" + validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("ACCEPTED"));

        // 9. Reject duplicate webhook event replay
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + ts + ",v1=" + validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isConflict());

        // 10. Restaurant marks READY -> async dispatch creates offer
        mockMvc.perform(post("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + restaurantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"READY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));

        // Wait up to 10s for RabbitMQ worker to create a pending offer
        UUID orderUuid = UUID.fromString(orderId);
        long deadline = System.currentTimeMillis() + 10_000;
        RiderOfferEntity pendingOffer = null;
        while (System.currentTimeMillis() < deadline) {
            List<RiderOfferEntity> all = offerRepository.findAll();
            pendingOffer = all.stream()
                    .filter(o -> o.getOrder().getId().equals(orderUuid) && o.getStatus() == OfferStatus.PENDING)
                    .findFirst().orElse(null);
            if (pendingOffer != null) {
                break;
            }
            Thread.sleep(150);
        }
        assertThat(pendingOffer).isNotNull();

        UUID offerId = pendingOffer.getId();
        UUID assignedCandidateId = pendingOffer.getRider().getId();
        String assignedToken = findTokenForRider(actors.get("riders"), assignedCandidateId.toString());

        // 11. Concurrency test: 10 parallel accepts on the same offer -> strictly 1 succeeds!
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch startGate = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < 10; i++) {
            futures.add(pool.submit(() -> {
                try {
                    startGate.await();
                    int code = mockMvc.perform(post("/api/riders/" + assignedCandidateId + "/offers/" + offerId + "/accept")
                                    .header("Authorization", "Bearer " + assignedToken))
                            .andReturn().getResponse().getStatus();
                    if (code == 200) successCount.incrementAndGet();
                    else if (code == 409) conflictCount.incrementAndGet();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }));
        }
        startGate.countDown();
        for (Future<?> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(successCount.get()).isEqualTo(1);
        assertThat(conflictCount.get()).isEqualTo(9);
        assertThat(assignmentRepository.findByOrderIdAndStatus(orderUuid, AssignmentStatus.ACTIVE)).isPresent();

        RiderEntity riderAfter = riderRepository.findById(assignedCandidateId).orElseThrow();
        assertThat(riderAfter.getActiveOrderCount()).isLessThanOrEqualTo(riderAfter.getCapacity());

        // 12. AI support returns real order status grounded in tools
        mockMvc.perform(post("/api/support/ask")
                        .header("Authorization", "Bearer " + customerAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Where is my order?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(orderId))
                .andExpect(jsonPath("$.orderStatus").value("READY"));
    }

    @Test
    void rejectsLateAcceptanceOfExpiredOffer() throws Exception {
        String actorsReq = """
                {
                  "riders": 1,
                  "restaurants": 1,
                  "customers": 1,
                  "near": { "lat": 28.6139, "lng": 77.2090 },
                  "rider_capacity": 2
                }
                """;
        JsonNode actors = objectMapper.readTree(
                mockMvc.perform(post("/api/eval/actors").contentType(MediaType.APPLICATION_JSON).content(actorsReq))
                        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()
        );
        String riderId = actors.get("riders").get(0).get("id").asText();
        String riderToken = actors.get("riders").get(0).get("token").asText();
        String restId = actors.get("restaurants").get(0).get("id").asText();
        String custToken = actors.get("customers").get(0).get("token").asText();
        String menuItemId = objectMapper.readTree(
                mockMvc.perform(get("/api/restaurants/" + restId + "/menu")).andReturn().getResponse().getContentAsString()
        ).get(0).get("id").asText();

        String orderBody = """
                {"restaurantId":"%s","items":[{"menuItemId":"%s","quantity":1}],"deliveryLat":28.62,"deliveryLng":77.21}
                """.formatted(restId, menuItemId);
        String orderId = objectMapper.readTree(
                mockMvc.perform(post("/api/orders").header("Authorization", "Bearer " + custToken)
                        .contentType(MediaType.APPLICATION_JSON).content(orderBody))
                        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()
        ).get("id").asText();

        OrderEntity order = orderRepository.findById(UUID.fromString(orderId)).orElseThrow();
        order.setStatus(OrderStatus.READY);
        orderRepository.save(order);

        RiderEntity rider = riderRepository.findById(UUID.fromString(riderId)).orElseThrow();
        RiderOfferEntity expiredOffer = new RiderOfferEntity();
        expiredOffer.setOrder(order);
        expiredOffer.setRider(rider);
        expiredOffer.setStatus(OfferStatus.PENDING);
        expiredOffer.setOfferedAt(Instant.now().minus(Duration.ofSeconds(60)));
        expiredOffer.setExpiresAt(Instant.now().minus(Duration.ofSeconds(5)));
        expiredOffer = offerRepository.save(expiredOffer);

        mockMvc.perform(post("/api/riders/" + riderId + "/offers/" + expiredOffer.getId() + "/accept")
                        .header("Authorization", "Bearer " + riderToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OFFER_EXPIRED"));
    }

    private String findTokenForRider(JsonNode riders, String riderId) {
        for (JsonNode r : riders) {
            if (riderId.equals(r.get("id").asText())) {
                return r.get("token").asText();
            }
        }
        throw new IllegalStateException("Token not found for rider " + riderId);
    }
}
