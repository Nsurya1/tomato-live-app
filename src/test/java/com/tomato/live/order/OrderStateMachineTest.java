package com.tomato.live.order;

import com.tomato.live.auth.Role;
import com.tomato.live.common.exception.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderStateMachineTest {

    @Test
    void allowsHappyPathTransitions() {
        assertThatCode(() -> OrderStateMachine.validateTransition(OrderStatus.PLACED, OrderStatus.ACCEPTED, true))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.validateTransition(OrderStatus.ACCEPTED, OrderStatus.READY, false))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.validateTransition(OrderStatus.READY, OrderStatus.PICKED_UP, false))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.validateTransition(OrderStatus.PICKED_UP, OrderStatus.DELIVERED, false))
                .doesNotThrowAnyException();
    }

    @Test
    void blocksPlacedToAcceptedWithoutPaymentWebhook() {
        assertThatThrownBy(() -> OrderStateMachine.validateTransition(OrderStatus.PLACED, OrderStatus.ACCEPTED, false))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("payment webhook");
    }

    @Test
    void blocksIllegalTransitions() {
        assertThatThrownBy(() -> OrderStateMachine.validateTransition(OrderStatus.PLACED, OrderStatus.READY, false))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> OrderStateMachine.validateTransition(OrderStatus.DELIVERED, OrderStatus.CANCELLED, false))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> OrderStateMachine.validateTransition(OrderStatus.PICKED_UP, OrderStatus.CANCELLED, false))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void enforcesCancellationRoleRules() {
        assertThat(OrderStateMachine.isRoleAllowedForCancellation(OrderStatus.PLACED, Role.CUSTOMER)).isTrue();
        assertThat(OrderStateMachine.isRoleAllowedForCancellation(OrderStatus.ACCEPTED, Role.CUSTOMER)).isTrue();
        assertThat(OrderStateMachine.isRoleAllowedForCancellation(OrderStatus.READY, Role.CUSTOMER)).isFalse();
        assertThat(OrderStateMachine.isRoleAllowedForCancellation(OrderStatus.READY, Role.RESTAURANT)).isTrue();
        assertThat(OrderStateMachine.isRoleAllowedForCancellation(OrderStatus.PICKED_UP, Role.ADMIN)).isFalse();
    }
}
