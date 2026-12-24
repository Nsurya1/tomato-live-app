package com.tomato.live.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomato.live.common.response.ApiErrorResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ApiErrorResponseSerializationTest {

    @Test
    void errorResponseIncludesRequiredFields() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        ApiErrorResponse error = ApiErrorResponse.of(
                400,
                "VALIDATION_ERROR",
                "Invalid request",
                "/api/orders",
                List.of("restaurantId: must not be null")
        );

        String json = mapper.writeValueAsString(error);
        var tree = mapper.readTree(json);

        assertThat(tree.hasNonNull("timestamp")).isTrue();
        assertThat(tree.get("status").asInt()).isEqualTo(400);
        assertThat(tree.get("error").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(tree.get("message").asText()).isEqualTo("Invalid request");
        assertThat(tree.get("path").asText()).isEqualTo("/api/orders");
        assertThat(tree.get("details").isArray()).isTrue();
        assertThat(tree.get("details").get(0).asText()).contains("restaurantId");
    }
}
