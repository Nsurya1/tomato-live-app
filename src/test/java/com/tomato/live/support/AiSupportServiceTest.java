package com.tomato.live.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.auth.Role;
import com.tomato.live.config.AppProperties;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiSupportServiceTest {

    @Test
    void deterministicFallbackUsesRealBackendToolResults() {
        SupportToolsService tools = mock(SupportToolsService.class);
        UUID orderId = UUID.randomUUID();
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "c@test.local", Role.CUSTOMER);

        when(tools.resolveTargetOrderId(null, user)).thenReturn(orderId);
        when(tools.getOrderDetails(orderId, user)).thenReturn(new SupportDtos.OrderDetailsToolResult(
                orderId, OrderStatus.READY, new BigDecimal("250.00"), "Spice Kitchen", "SUCCEEDED", null, Instant.now()
        ));
        when(tools.getOrderStatus(orderId, user)).thenReturn(OrderStatus.READY);
        when(tools.getRiderLocation(orderId, user)).thenReturn(new SupportDtos.RiderLocationToolResult(
                orderId, null, null, null, null, false, false, "No rider has been assigned to this order yet."
        ));
        when(tools.calculateOrderETA(orderId, user)).thenReturn(new SupportDtos.EtaToolResult(
                orderId, 14, true, "Estimated from current status and distance."
        ));
        when(tools.getOrderDelayReason(orderId, user)).thenReturn(new SupportDtos.DelayReasonToolResult(
                orderId, DelayCategory.RIDER_UNAVAILABLE, true, "No available riders nearby."
        ));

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

        AiSupportService service = new AiSupportService(tools, props, RestClient.builder(), new ObjectMapper());
        SupportDtos.AskResponse response = service.ask(new SupportDtos.AskRequest("Why is my order late?", null), user);

        assertThat(response.provider()).isEqualTo("deterministic");
        assertThat(response.orderId()).isEqualTo(orderId);
        assertThat(response.orderStatus()).isEqualTo(OrderStatus.READY);
        assertThat(response.delayCategory()).isEqualTo(DelayCategory.RIDER_UNAVAILABLE);
        assertThat(response.toolsUsed()).containsExactlyInAnyOrder(
                "getOrderDetails", "getOrderStatus", "getRiderLocation", "calculateOrderETA", "getOrderDelayReason"
        );
        assertThat(response.answer()).contains("Spice Kitchen").contains("READY").contains("14 minute");
    }
}
