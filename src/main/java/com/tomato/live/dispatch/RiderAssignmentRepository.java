package com.tomato.live.dispatch;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiderAssignmentRepository extends JpaRepository<RiderAssignmentEntity, UUID> {
    Optional<RiderAssignmentEntity> findByOrderIdAndStatus(UUID orderId, AssignmentStatus status);

    @Query("SELECT a.order.id FROM RiderAssignmentEntity a WHERE a.rider.id = :riderId AND a.status = com.tomato.live.dispatch.AssignmentStatus.ACTIVE")
    List<UUID> findActiveOrderIdsByRiderId(@Param("riderId") UUID riderId);

    long countByStatus(AssignmentStatus status);
}
