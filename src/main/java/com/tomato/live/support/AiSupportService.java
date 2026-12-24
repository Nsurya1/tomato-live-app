package com.tomato.live.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.config.AppProperties;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.security.AuthenticatedUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.util.*;

@Service
public class AiSupportService {

    private static final Logger log = LoggerFactory.getLogger(AiSupportService.class);

    private final SupportToolsService toolsService;
    private final AppProperties.Ai aiProps;
    private final RestClient.Builder restClientBuilder;
    private final ObjectMapper objectMapper;

    public AiSupportService(
            SupportToolsService toolsService,
            AppProperties appProperties,
            RestClient.Builder restClientBuilder,
            ObjectMapper objectMapper
    ) {
        this.toolsService = toolsService;
        this.aiProps = appProperties.ai();
        this.restClientBuilder = restClientBuilder;
        this.objectMapper = objectMapper;
    }

    public SupportDtos.AskResponse ask(SupportDtos.AskRequest request, AuthenticatedUser principal) {
        UUID orderId = toolsService.resolveTargetOrderId(request.orderId(), principal);
        if (orderId == null) {
            return new SupportDtos.AskResponse(
                    "I could not find any orders on your account yet.",
                    null,
                    null,
                    DelayCategory.UNKNOWN,
                    "deterministic",
                    List.of(),
                    Map.of()
            );
        }

        if (aiProps.enabled() && StringUtils.hasText(aiProps.apiKey())
                && !"deterministic".equalsIgnoreCase(aiProps.provider())) {
            try {
                return askViaConfiguredLlm(orderId, request.question(), principal);
            } catch (Exception ex) {
                log.warn("Configured AI provider call failed, falling back to deterministic tools: {}", ex.getMessage());
            }
        }

        return askDeterministically(orderId, request.question(), principal);
    }

    private SupportDtos.AskResponse askDeterministically(
            UUID orderId,
            String question,
            AuthenticatedUser principal
    ) {
        List<String> toolsUsed = new ArrayList<>();
        Map<String, Object> data = new LinkedHashMap<>();

        SupportDtos.OrderDetailsToolResult details = toolsService.getOrderDetails(orderId, principal);
        toolsUsed.add("getOrderDetails");
        data.put("orderDetails", details);

        OrderStatus status = toolsService.getOrderStatus(orderId, principal);
        toolsUsed.add("getOrderStatus");
        data.put("orderStatus", status);

        SupportDtos.RiderLocationToolResult location = toolsService.getRiderLocation(orderId, principal);
        toolsUsed.add("getRiderLocation");
        data.put("riderLocation", location);

        SupportDtos.EtaToolResult eta = toolsService.calculateOrderETA(orderId, principal);
        toolsUsed.add("calculateOrderETA");
        data.put("eta", eta);

        SupportDtos.DelayReasonToolResult delay = toolsService.getOrderDelayReason(orderId, principal);
        toolsUsed.add("getOrderDelayReason");
        data.put("delayReason", delay);

        StringBuilder answer = new StringBuilder();
        answer.append("Your order from ").append(details.restaurantName())
                .append(" is currently ").append(status).append(".");

        if (location.available()) {
            answer.append(String.format(" Your assigned rider is at (%.5f, %.5f)%s.",
                    location.lat(), location.lng(),
                    location.online() ? "" : " (last ping is stale)"));
        } else {
            answer.append(" ").append(location.note());
        }

        if (eta.available() && eta.etaMinutes() != null) {
            if (eta.etaMinutes() == 0 && status == OrderStatus.DELIVERED) {
                answer.append(" It has already been delivered.");
            } else {
                answer.append(" Current ETA is approximately ").append(eta.etaMinutes()).append(" minute(s).");
            }
        } else {
            answer.append(" ETA is currently unavailable.");
        }

        String qLower = question.toLowerCase();
        if (delay.delayed() || qLower.contains("late") || qLower.contains("delay") || qLower.contains("why")) {
            answer.append(" Delay status [").append(delay.category()).append("]: ").append(delay.explanation());
        }

        return new SupportDtos.AskResponse(
                answer.toString(),
                orderId,
                status,
                delay.category(),
                "deterministic",
                toolsUsed,
                data
        );
    }

    private SupportDtos.AskResponse askViaConfiguredLlm(
            UUID orderId,
            String question,
            AuthenticatedUser principal
    ) throws Exception {
        RestClient client = restClientBuilder.baseUrl(aiProps.baseUrl()).build();
        List<String> toolsUsed = new ArrayList<>();
        Map<String, Object> toolData = new LinkedHashMap<>();

        String systemPrompt = """
                You are Tomato Live customer support. Only answer using facts returned by tool calls.
                Never invent order status, rider location, or ETA. Never offer to modify order status.
                The authenticated customer's target orderId is: %s.
                """.formatted(orderId);

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt));
        messages.add(Map.of("role", "user", "content", question));

        List<Map<String, Object>> tools = buildToolDefinitions();

        String rawResponse = client.post()
                .uri("/chat/completions")
                .header("Authorization", "Bearer " + aiProps.apiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "model", aiProps.model(),
                        "messages", messages,
                        "tools", tools,
                        "tool_choice", "auto"
                ))
                .retrieve()
                .body(String.class);

        JsonNode root = objectMapper.readTree(rawResponse);
        JsonNode messageNode = root.path("choices").get(0).path("message");
        JsonNode toolCalls = messageNode.path("tool_calls");

        if (toolCalls.isArray() && !toolCalls.isEmpty()) {
            messages.add(objectMapper.convertValue(messageNode, Map.class));
            for (JsonNode call : toolCalls) {
                String callId = call.path("id").asText();
                String toolName = call.path("function").path("name").asText();
                Object result = executeTool(toolName, orderId, principal);
                toolsUsed.add(toolName);
                toolData.put(toolName, result);

                messages.add(Map.of(
                        "role", "tool",
                        "tool_call_id", callId,
                        "content", objectMapper.writeValueAsString(result)
                ));
            }

            String finalRaw = client.post()
                    .uri("/chat/completions")
                    .header("Authorization", "Bearer " + aiProps.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "model", aiProps.model(),
                            "messages", messages
                    ))
                    .retrieve()
                    .body(String.class);

            JsonNode finalRoot = objectMapper.readTree(finalRaw);
            String answer = finalRoot.path("choices").get(0).path("message").path("content").asText();
            OrderStatus status = toolsService.getOrderStatus(orderId, principal);
            SupportDtos.DelayReasonToolResult delay = toolsService.getOrderDelayReason(orderId, principal);

            return new SupportDtos.AskResponse(answer, orderId, status, delay.category(), aiProps.provider(), toolsUsed, toolData);
        }

        // If LLM skipped tool calls, enforce grounded tool lookup via deterministic fallback
        return askDeterministically(orderId, question, principal);
    }

    private Object executeTool(String toolName, UUID orderId, AuthenticatedUser principal) {
        return switch (toolName) {
            case "getOrderDetails" -> toolsService.getOrderDetails(orderId, principal);
            case "getOrderStatus" -> Map.of("orderId", orderId, "status", toolsService.getOrderStatus(orderId, principal));
            case "getRiderLocation" -> toolsService.getRiderLocation(orderId, principal);
            case "calculateOrderETA" -> toolsService.calculateOrderETA(orderId, principal);
            case "getOrderDelayReason" -> toolsService.getOrderDelayReason(orderId, principal);
            default -> Map.of("error", "Unknown tool: " + toolName);
        };
    }

    private List<Map<String, Object>> buildToolDefinitions() {
        return List.of(
                toolSpec("getOrderDetails", "Get real order details including restaurant, status, payment status, and total"),
                toolSpec("getOrderStatus", "Get current authoritative status of the order"),
                toolSpec("getRiderLocation", "Get latest live GPS coordinates for the assigned rider"),
                toolSpec("calculateOrderETA", "Calculate current ETA in minutes from real distance and status"),
                toolSpec("getOrderDelayReason", "Classify and explain any delay affecting the order")
        );
    }

    private Map<String, Object> toolSpec(String name, String description) {
        return Map.of(
                "type", "function",
                "function", Map.of(
                        "name", name,
                        "description", description,
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "orderId", Map.of("type", "string", "description", "Target order UUID")
                                ),
                                "required", List.of("orderId")
                        )
                )
        );
    }
}
