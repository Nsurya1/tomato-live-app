package com.tomato.live.customer;

import com.tomato.live.config.OpenApiConfig;
import com.tomato.live.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/customers")
@Tag(name = "Customers", description = "Customer profile endpoints")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class CustomerController {

    private final CustomerService customerService;

    public CustomerController(CustomerService customerService) {
        this.customerService = customerService;
    }

    @GetMapping("/me")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "Get authenticated customer profile")
    public ResponseEntity<CustomerDtos.CustomerResponse> getMe() {
        return ResponseEntity.ok(customerService.getMyProfile(SecurityUtils.currentUser()));
    }

    @PutMapping("/me")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "Update authenticated customer profile and default address")
    public ResponseEntity<CustomerDtos.CustomerResponse> updateMe(
            @Valid @RequestBody CustomerDtos.UpdateCustomerRequest request
    ) {
        return ResponseEntity.ok(customerService.updateMyProfile(SecurityUtils.currentUser(), request));
    }
}
