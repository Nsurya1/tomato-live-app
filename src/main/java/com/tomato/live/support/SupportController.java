package com.tomato.live.support;

import com.tomato.live.config.OpenApiConfig;
import com.tomato.live.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/support")
@Tag(name = "AI Support", description = "Tool-grounded customer support assistant with deterministic fallback")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class SupportController {

    private final AiSupportService aiSupportService;

    public SupportController(AiSupportService aiSupportService) {
        this.aiSupportService = aiSupportService;
    }

    @PostMapping("/ask")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    @Operation(summary = "Ask about order status, live location, ETA, or delay reason")
    public ResponseEntity<SupportDtos.AskResponse> ask(@Valid @RequestBody SupportDtos.AskRequest request) {
        return ResponseEntity.ok(aiSupportService.ask(request, SecurityUtils.currentUser()));
    }
}
