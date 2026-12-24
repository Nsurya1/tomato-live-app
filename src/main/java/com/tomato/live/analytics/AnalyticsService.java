package com.tomato.live.analytics;

import com.tomato.live.dispatch.AssignmentStatus;
import com.tomato.live.dispatch.DispatchAttemptEntity;
import com.tomato.live.dispatch.DispatchAttemptRepository;
import com.tomato.live.dispatch.RiderAssignmentRepository;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.rider.RiderRepository;
import com.tomato.live.rider.RiderStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AnalyticsService {

    private final OrderRepository orderRepository;
    private final RiderRepository riderRepository;
    private final RiderAssignmentRepository assignmentRepository;
    private final DispatchAttemptRepository dispatchAttemptRepository;

    public AnalyticsService(
            OrderRepository orderRepository,
            RiderRepository riderRepository,
            RiderAssignmentRepository assignmentRepository,
            DispatchAttemptRepository dispatchAttemptRepository
    ) {
        this.orderRepository = orderRepository;
        this.riderRepository = riderRepository;
        this.assignmentRepository = assignmentRepository;
        this.dispatchAttemptRepository = dispatchAttemptRepository;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getOverview() {
        Map<String, Long> ordersByStatus = new LinkedHashMap<>();
        for (Object[] row : orderRepository.countGroupedByStatus()) {
            ordersByStatus.put(String.valueOf(row[0]), ((Number) row[1]).longValue());
        }

        Map<String, Long> dispatchOutcomes = new LinkedHashMap<>();
        for (Object[] row : dispatchAttemptRepository.countGroupedByOutcome()) {
            dispatchOutcomes.put(String.valueOf(row[0]), ((Number) row[1]).longValue());
        }

        Double avgLatency = dispatchAttemptRepository.findAverageOfferDispatchLatencyMs();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalOrders", orderRepository.count());
        result.put("ordersByStatus", ordersByStatus);
        result.put("totalRiders", riderRepository.count());
        result.put("onlineOrBusyRiders", riderRepository.countByStatusNot(RiderStatus.OFFLINE));
        result.put("activeAssignments", assignmentRepository.countByStatus(AssignmentStatus.ACTIVE));
        result.put("avgOfferDispatchLatencyMs", avgLatency != null ? avgLatency : 0.0);
        result.put("dispatchOutcomes", dispatchOutcomes);
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getDelayBreakdown() {
        Map<String, Long> delaysByCategory = new LinkedHashMap<>();
        for (Object[] row : orderRepository.countGroupedByDelayReason()) {
            delaysByCategory.put(String.valueOf(row[0]), ((Number) row[1]).longValue());
        }
        return Map.of("delaysByCategory", delaysByCategory);
    }

    @Transactional(readOnly = true)
    public List<DispatchAttemptEntity> getRecentDispatchAttempts() {
        return dispatchAttemptRepository.findAll().stream()
                .sorted((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt()))
                .limit(200)
                .toList();
    }
}
