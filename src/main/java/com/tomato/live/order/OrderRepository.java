package com.tomato.live.order;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<OrderEntity, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM OrderEntity o WHERE o.id = :id")
    Optional<OrderEntity> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            SELECT o FROM OrderEntity o
            JOIN FETCH o.customer c
            JOIN FETCH c.user
            JOIN FETCH o.restaurant r
            LEFT JOIN FETCH o.assignedRider ar
            WHERE o.id = :id
            """)
    Optional<OrderEntity> findWithAssociationsById(@Param("id") UUID id);

    List<OrderEntity> findByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    Optional<OrderEntity> findTopByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    List<OrderEntity> findByRestaurantIdOrderByCreatedAtDesc(UUID restaurantId);

    List<OrderEntity> findByAssignedRiderIdAndStatusIn(UUID riderId, List<OrderStatus> statuses);

    long countByStatus(OrderStatus status);

    @Query("SELECT o.status, COUNT(o) FROM OrderEntity o GROUP BY o.status")
    List<Object[]> countGroupedByStatus();

    @Query("SELECT o.delayReason, COUNT(o) FROM OrderEntity o WHERE o.delayReason IS NOT NULL GROUP BY o.delayReason")
    List<Object[]> countGroupedByDelayReason();
}
