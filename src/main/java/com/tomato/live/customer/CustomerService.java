package com.tomato.live.customer;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.validation.GeoValidation;
import com.tomato.live.security.AuthenticatedUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerService {

    private final CustomerRepository customerRepository;

    public CustomerService(CustomerRepository customerRepository) {
        this.customerRepository = customerRepository;
    }

    @Transactional(readOnly = true)
    public CustomerDtos.CustomerResponse getMyProfile(AuthenticatedUser principal) {
        CustomerEntity customer = requireCustomer(principal);
        return toResponse(customer);
    }

    @Transactional
    public CustomerDtos.CustomerResponse updateMyProfile(
            AuthenticatedUser principal,
            CustomerDtos.UpdateCustomerRequest request
    ) {
        CustomerEntity customer = requireCustomer(principal);

        if (request.defaultLat() != null && request.defaultLng() != null) {
            GeoValidation.validateCoordinates(request.defaultLat(), request.defaultLng());
            customer.setDefaultLat(request.defaultLat());
            customer.setDefaultLng(request.defaultLng());
        }
        if (request.defaultAddress() != null) {
            customer.setDefaultAddress(request.defaultAddress());
        }
        if (request.fullName() != null && !request.fullName().isBlank()) {
            customer.getUser().setFullName(request.fullName().trim());
        }
        if (request.phone() != null) {
            customer.getUser().setPhone(request.phone());
        }

        customer = customerRepository.save(customer);
        return toResponse(customer);
    }

    private CustomerEntity requireCustomer(AuthenticatedUser principal) {
        return customerRepository.findByUserId(principal.userId())
                .orElseThrow(() -> ApiException.notFound("Customer profile not found"));
    }

    private CustomerDtos.CustomerResponse toResponse(CustomerEntity c) {
        return new CustomerDtos.CustomerResponse(
                c.getId(),
                c.getUser().getId(),
                c.getUser().getEmail(),
                c.getUser().getFullName(),
                c.getUser().getPhone(),
                c.getDefaultLat(),
                c.getDefaultLng(),
                c.getDefaultAddress(),
                c.getCreatedAt()
        );
    }
}
