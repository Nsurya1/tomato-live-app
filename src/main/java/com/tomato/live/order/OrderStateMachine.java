package com.tomato.live.order;

import com.tomato.live.auth.Role;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.ErrorCode;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public final class OrderStateMachine {

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED_TRANSITIONS = new EnumMap<>(OrderStatus.class);

    static {
        ALLOWED_TRANSITIONS.put(OrderStatus.PLACED, EnumSet.of(OrderStatus.ACCEPTED, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.ACCEPTED, EnumSet.of(OrderStatus.READY, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.READY, EnumSet.of(OrderStatus.PICKED_UP, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.PICKED_UP, EnumSet.of(OrderStatus.DELIVERED));
        ALLOWED_TRANSITIONS.put(OrderStatus.DELIVERED, EnumSet.noneOf(OrderStatus.class));
        ALLOWED_TRANSITIONS.put(OrderStatus.CANCELLED, EnumSet.noneOf(OrderStatus.class));
    }

    private OrderStateMachine() {
    }

    public static void validateTransition(OrderStatus from, OrderStatus to, boolean fromPaymentWebhook) {
        if (from == to) {
            throw ApiException.conflict(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Order is already in state " + to);
        }
        Set<OrderStatus> allowed = ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
        if (!allowed.contains(to)) {
            throw ApiException.conflict(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Cannot transition order from " + from + " to " + to);
        }
        if (from == OrderStatus.PLACED && to == OrderStatus.ACCEPTED && !fromPaymentWebhook) {
            throw ApiException.conflict(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Order can only transition to ACCEPTED after verified payment webhook");
        }
    }

    public static boolean isRoleAllowedForCancellation(OrderStatus from, Role role) {
        return switch (from) {
            case PLACED, ACCEPTED -> role == Role.CUSTOMER || role == Role.RESTAURANT || role == Role.ADMIN;
            case READY -> role == Role.RESTAURANT || role == Role.ADMIN;
            default -> false;
        };
    }
}
