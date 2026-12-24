package com.tomato.live.rider;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiderRepository extends JpaRepository<RiderEntity, UUID> {

    Optional<RiderEntity> findByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RiderEntity r WHERE r.id = :id")
    Optional<RiderEntity> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT r FROM RiderEntity r WHERE r.id IN :ids AND r.status <> com.tomato.live.rider.RiderStatus.OFFLINE AND r.activeOrderCount < r.capacity")
    List<RiderEntity> findEligibleByIds(@Param("ids") Collection<UUID> ids);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE riders
            SET active_order_count = active_order_count + 1,
                status = CASE WHEN active_order_count + 1 >= capacity THEN 'BUSY' ELSE 'ONLINE' END,
                updated_at = NOW()
            WHERE id = :riderId AND active_order_count < capacity
            """, nativeQuery = true)
    int reserveCapacityAtomically(@Param("riderId") UUID riderId);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE riders
            SET active_order_count = GREATEST(0, active_order_count - 1),
                status = CASE WHEN status = 'OFFLINE' THEN 'OFFLINE' ELSE 'ONLINE' END,
                updated_at = NOW()
            WHERE id = :riderId AND active_order_count > 0
            """, nativeQuery = true)
    int releaseCapacityAtomically(@Param("riderId") UUID riderId);

    @Modifying
    @Query(value = """
            UPDATE riders
            SET status = 'OFFLINE', updated_at = NOW()
            WHERE id IN (:riderIds) AND status <> 'OFFLINE'
            """, nativeQuery = true)
    int markOfflineBatch(@Param("riderIds") Collection<UUID> riderIds);

    @Modifying
    @Query(value = """
            UPDATE riders
            SET status = CASE WHEN active_order_count >= capacity THEN 'BUSY' ELSE 'ONLINE' END,
                last_seen_at = :seenAt,
                last_lat = :lat,
                last_lng = :lng,
                updated_at = NOW()
            WHERE id = :riderId AND status = 'OFFLINE'
            """, nativeQuery = true)
    int markOnlineIfOffline(@Param("riderId") UUID riderId, @Param("seenAt") Instant seenAt, @Param("lat") double lat, @Param("lng") double lng);

    long countByStatusNot(RiderStatus status);
}
