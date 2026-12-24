package com.tomato.live.dispatch;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiderOfferRepository extends JpaRepository<RiderOfferEntity, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM RiderOfferEntity f WHERE f.id = :id")
    Optional<RiderOfferEntity> findByIdForUpdate(@Param("id") UUID id);

    List<RiderOfferEntity> findByRiderIdAndStatusAndExpiresAtAfterOrderByOfferedAtDesc(
            UUID riderId, OfferStatus status, Instant now
    );

    boolean existsByOrderIdAndStatus(UUID orderId, OfferStatus status);

    boolean existsByRiderIdAndStatusAndExpiresAtAfter(UUID riderId, OfferStatus status, Instant now);

    @Query("SELECT DISTINCT f.rider.id FROM RiderOfferEntity f WHERE f.order.id = :orderId")
    List<UUID> findTriedRiderIdsByOrderId(@Param("orderId") UUID orderId);

    @Query("SELECT f.id FROM RiderOfferEntity f WHERE f.status = com.tomato.live.dispatch.OfferStatus.PENDING AND f.expiresAt <= :now")
    List<UUID> findExpiredPendingOfferIds(@Param("now") Instant now);

    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE RiderOfferEntity f
            SET f.status = com.tomato.live.dispatch.OfferStatus.EXPIRED,
                f.respondedAt = :now
            WHERE f.id = :offerId
              AND f.status = com.tomato.live.dispatch.OfferStatus.PENDING
              AND f.expiresAt <= :now
            """)
    int expireIfPastDeadline(@Param("offerId") UUID offerId, @Param("now") Instant now);

    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE RiderOfferEntity f
            SET f.status = com.tomato.live.dispatch.OfferStatus.CANCELLED,
                f.respondedAt = :now
            WHERE f.order.id = :orderId
              AND f.id <> :acceptedOfferId
              AND f.status = com.tomato.live.dispatch.OfferStatus.PENDING
            """)
    int cancelOtherPendingOffersForOrder(
            @Param("orderId") UUID orderId,
            @Param("acceptedOfferId") UUID acceptedOfferId,
            @Param("now") Instant now
    );

    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE RiderOfferEntity f
            SET f.status = com.tomato.live.dispatch.OfferStatus.CANCELLED,
                f.respondedAt = :now
            WHERE f.order.id = :orderId
              AND f.status = com.tomato.live.dispatch.OfferStatus.PENDING
            """)
    int cancelAllPendingOffersForOrder(@Param("orderId") UUID orderId, @Param("now") Instant now);

    long countByOrderIdAndStatus(UUID orderId, OfferStatus status);
}
