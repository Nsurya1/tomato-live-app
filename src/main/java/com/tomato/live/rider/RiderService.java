package com.tomato.live.rider;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.security.AuthenticatedUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class RiderService {

    private final RiderRepository riderRepository;

    public RiderService(RiderRepository riderRepository) {
        this.riderRepository = riderRepository;
    }

    @Transactional(readOnly = true)
    public RiderDtos.RiderResponse getRider(UUID riderId, AuthenticatedUser principal) {
        RiderEntity rider = requireOwnedOrAdmin(riderId, principal);
        return toResponse(rider);
    }

    @Transactional
    public RiderDtos.RiderResponse updateStatus(
            UUID riderId,
            RiderDtos.UpdateRiderStatusRequest request,
            AuthenticatedUser principal
    ) {
        RiderEntity rider = requireOwnedOrAdmin(riderId, principal);
        rider.setStatus(request.status());
        return toResponse(riderRepository.save(rider));
    }

    public RiderEntity requireOwnedOrAdmin(UUID riderId, AuthenticatedUser principal) {
        RiderEntity rider = riderRepository.findById(riderId)
                .orElseThrow(() -> ApiException.notFound("Rider not found"));
        if (!principal.isAdmin() && !rider.getId().equals(principal.actorId())) {
            throw ApiException.forbidden("You do not have access to this rider profile");
        }
        return rider;
    }

    public RiderDtos.RiderResponse toResponse(RiderEntity r) {
        return new RiderDtos.RiderResponse(
                r.getId(),
                r.getUser().getId(),
                r.getUser().getFullName(),
                r.getVehicleType(),
                r.getCapacity(),
                r.getActiveOrderCount(),
                r.getStatus(),
                r.getLastSeenAt(),
                r.getLastLat(),
                r.getLastLng()
        );
    }
}
