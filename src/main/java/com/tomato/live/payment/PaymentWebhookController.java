package com.tomato.live.payment;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/payments")
@Tag(name = "Payments", description = "HMAC-SHA256 verified payment webhook processing")
public class PaymentWebhookController {

    private final PaymentWebhookService webhookService;

    public PaymentWebhookController(PaymentWebhookService webhookService) {
        this.webhookService = webhookService;
    }

    @PostMapping(value = "/webhook", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Process signed payment provider webhook event",
            description = "Requires X-Signature: t=<unix_seconds>,v1=<hex_hmac_sha256> computed over '<t>.<raw_body>' using PAYMENT_WEBHOOK_SECRET."
    )
    public ResponseEntity<PaymentWebhookDtos.WebhookResponse> handleWebhook(
            @Parameter(description = "HMAC-SHA256 signature header: t=<unix_seconds>,v1=<hex>")
            @RequestHeader(value = "X-Signature", required = false) String signatureHeader,
            @RequestBody String rawBody
    ) {
        return ResponseEntity.ok(webhookService.processWebhook(signatureHeader, rawBody));
    }
}
