package com.tomato.live.evaluation;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/eval")
@ConditionalOnProperty(name = "app.eval.enabled", havingValue = "true")
@Tag(name = "Evaluation Hooks", description = "Test actor seeding endpoints (exposed ONLY when EVAL_ENABLED=true)")
public class EvalController {

    private final EvalService evalService;

    public EvalController(EvalService evalService) {
        this.evalService = evalService;
    }

    @PostMapping("/actors")
    @Operation(summary = "Seed riders, restaurants, and customers near a coordinate and return JWT tokens")
    public ResponseEntity<EvalDtos.CreateActorsResponse> createActors(
            @Valid @RequestBody EvalDtos.CreateActorsRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(evalService.createActors(request));
    }
}
