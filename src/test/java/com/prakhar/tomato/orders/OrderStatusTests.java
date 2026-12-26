package com.prakhar.tomato.orders;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class OrderStatusTests {
    private static final Set<String> FORWARD_AND_CANCEL_EDGES = Set.of(
            "PLACED:ACCEPTED", "PLACED:CANCELLED",
            "ACCEPTED:READY", "ACCEPTED:CANCELLED",
            "READY:PICKED_UP", "READY:CANCELLED",
            "PICKED_UP:DELIVERED");

    static Stream<Arguments> allPairs() {
        return Stream.of(OrderStatus.values()).flatMap(from -> Stream.of(OrderStatus.values())
                .map(to -> Arguments.of(from, to,
                        from == to || FORWARD_AND_CANCEL_EDGES.contains(from.name() + ":" + to.name()))));
    }

    @ParameterizedTest(name = "{0} -> {1}: allowed={2}")
    @MethodSource("allPairs")
    void implementsTheDocumentedStateGraph(OrderStatus from, OrderStatus to, boolean allowed) {
        assertThat(from.canTransitionTo(to)).isEqualTo(allowed);
    }
}
