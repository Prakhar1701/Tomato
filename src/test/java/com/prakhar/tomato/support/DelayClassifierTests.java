package com.prakhar.tomato.support;

import com.prakhar.tomato.orders.OrderStatus;
import com.prakhar.tomato.riders.location.dto.RiderLocationResponse;
import com.prakhar.tomato.tracking.TrackingEvent.LocationStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;

import static com.prakhar.tomato.orders.OrderStatus.*;
import static com.prakhar.tomato.support.DelayClassifier.Lateness.UNKNOWN;
import static com.prakhar.tomato.support.DelayClassifier.Reason.*;
import static com.prakhar.tomato.tracking.TrackingEvent.LocationStatus.*;
import static org.assertj.core.api.Assertions.assertThat;

class DelayClassifierTests {
    private static final Instant OBSERVED = Instant.parse("2026-12-27T12:00:00Z");
    private final DelayClassifier classifier = new DelayClassifier();

    static Stream<Arguments> observedStages() {
        return Stream.of(
                Arguments.of(PLACED, false, false, false, 0, UNASSIGNED,
                        PAYMENT_PENDING, "Payment confirmation has not been recorded"),
                Arguments.of(PLACED, true, false, false, 0, UNASSIGNED,
                        RESTAURANT_ACCEPTANCE_PENDING, "restaurant has not accepted"),
                Arguments.of(ACCEPTED, true, false, false, 0, UNASSIGNED,
                        PREPARATION_PENDING, "has not marked it ready"),
                Arguments.of(READY, true, false, true, 0, UNASSIGNED,
                        RIDER_ACCEPTANCE_PENDING, "rider offer is open"),
                Arguments.of(READY, true, false, false, 0, UNASSIGNED,
                        RIDER_ASSIGNMENT_PENDING, "waiting for a rider assignment"),
                Arguments.of(READY, true, false, false, 2, UNASSIGNED,
                        RIDER_ASSIGNMENT_PENDING, "earlier rider offer expired"),
                Arguments.of(READY, true, true, false, 0, ONLINE,
                        PICKUP_PENDING, "not been marked picked up"),
                Arguments.of(PICKED_UP, true, true, false, 0, ONLINE,
                        DELIVERY_IN_PROGRESS, "not been marked delivered"),
                Arguments.of(READY, true, true, false, 0, OFFLINE,
                        RIDER_LOCATION_STALE, "no fresh location"),
                Arguments.of(PICKED_UP, true, true, false, 0, OFFLINE,
                        RIDER_LOCATION_STALE, "no fresh location"),
                Arguments.of(READY, true, true, false, 0, UNAVAILABLE,
                        LOCATION_UNAVAILABLE, "location store could not provide"),
                Arguments.of(PICKED_UP, true, true, false, 0, UNAVAILABLE,
                        LOCATION_UNAVAILABLE, "location store could not provide"),
                Arguments.of(DELIVERED, true, true, false, 2, OFFLINE,
                        COMPLETED, "marked delivered"),
                Arguments.of(OrderStatus.CANCELLED, true, true, false, 2, UNAVAILABLE,
                        DelayClassifier.Reason.CANCELLED, "cancelled")
        );
    }

    static Stream<Arguments> statusAges() {
        return Stream.of(
                Arguments.of(OBSERVED.minusSeconds(30), OBSERVED, 30L),
                Arguments.of(OBSERVED, OBSERVED, 0L),
                Arguments.of(OBSERVED.plusSeconds(5), OBSERVED, 0L),
                Arguments.of(OBSERVED.minusMillis(499), OBSERVED, 0L)
        );
    }

    @ParameterizedTest(name = "{0}, paid={1}, assigned={2}, presence={5} -> {6}")
    @MethodSource("observedStages")
    void classifiesObservedFactsWithoutInventingACauseOrDeadline(
            OrderStatus status, boolean paid, boolean assigned, boolean liveOffer, int expiredOffers,
            LocationStatus location, DelayClassifier.Reason expected, String evidence) {
        var snapshot = snapshot(status, paid, assigned, liveOffer, expiredOffers, location,
                OBSERVED.minusSeconds(90), OBSERVED);

        var assessment = classifier.classify(snapshot);

        assertThat(assessment.reason()).isEqualTo(expected);
        assertThat(assessment.explanation()).contains(evidence)
                .doesNotContain("traffic", "overloaded", "no riders available", "is late");
        assertThat(assessment.ageInStatusSeconds()).isEqualTo(90);
        assertThat(assessment.lateness()).isEqualTo(UNKNOWN);
    }

    @ParameterizedTest
    @MethodSource("statusAges")
    void reportsElapsedWholeSecondsAndClampsNegativeClockDifferences(
            Instant changedAt, Instant observedAt, long expected) {
        var snapshot = snapshot(ACCEPTED, true, false, false, 0, UNASSIGNED, changedAt, observedAt);

        assertThat(classifier.classify(snapshot).ageInStatusSeconds()).isEqualTo(expected);
    }

    @Test
    void aLongWaitAloneDoesNotProveLatenessOrThatNoRidersAreAvailable() {
        var snapshot = snapshot(READY, true, false, false, 0, UNASSIGNED,
                OBSERVED.minusSeconds(7_200), OBSERVED);

        var assessment = classifier.classify(snapshot);

        assertThat(assessment.reason()).isEqualTo(RIDER_ASSIGNMENT_PENDING);
        assertThat(assessment.ageInStatusSeconds()).isEqualTo(7_200);
        assertThat(assessment.lateness()).isEqualTo(UNKNOWN);
        assertThat(assessment.explanation()).doesNotContain("late", "no riders", "traffic");
    }

    private SupportSnapshot snapshot(OrderStatus status, boolean paid, boolean assigned,
                                     boolean liveOffer, int expiredOffers, LocationStatus location,
                                     Instant changedAt, Instant observedAt) {
        var position = location == ONLINE
                ? new RiderLocationResponse.Location(new BigDecimal("28.619"), new BigDecimal("77.209"),
                observedAt, observedAt)
                : null;
        return new SupportSnapshot(UUID.randomUUID(), status, new BigDecimal("250.00"), paid,
                assigned ? UUID.randomUUID() : null, changedAt, observedAt, liveOffer, expiredOffers,
                location, position);
    }
}
