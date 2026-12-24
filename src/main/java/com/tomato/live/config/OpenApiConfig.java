package com.tomato.live.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    public static final String BEARER_AUTH_SCHEME = "bearerAuth";

    @Bean
    public OpenAPI tomatoLiveOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Tomato Live API")
                        .version("1.0.0")
                        .description("""
                                Production backend for Food Order Dispatch & Live Rider Tracking.
                                
                                Key capabilities:
                                - JWT authentication & RBAC (CUSTOMER, RESTAURANT, RIDER, ADMIN)
                                - Idempotent order creation & server-side pricing
                                - HMAC-SHA256 payment webhook verification (`X-Signature: t=<unix_seconds>,v1=<hex>`)
                                - Redis GEO high-frequency rider location tracking & 60s offline detection
                                - RabbitMQ asynchronous dispatch & PostgreSQL pessimistic/atomic rider assignment
                                - Real-time SSE live tracking (`GET /api/orders/{id}/track`)
                                - Tool-grounded AI customer support (`POST /api/support/ask`)
                                - Delay analytics & evaluation hooks (`EVAL_ENABLED=true`)
                                """)
                        .contact(new Contact().name("Tomato Live Engineering")))
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH_SCHEME, new SecurityScheme()
                                .name(BEARER_AUTH_SCHEME)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Provide JWT access token obtained from /api/auth/login or /api/eval/actors")));
    }
}
