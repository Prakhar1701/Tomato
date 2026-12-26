package com.prakhar.tomato.support;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class DelayClassifier {
    public Assessment classify(SupportSnapshot snapshot) {
        long age = Math.max(0L, Duration.between(snapshot.statusChangedAt(), snapshot.observedAt()).getSeconds());
        return switch (snapshot.status()) {
            case DELIVERED -> assessment(Reason.COMPLETED, "The order is marked delivered.", age);
            case CANCELLED -> assessment(Reason.CANCELLED, "The order is cancelled.", age);
            case PLACED -> snapshot.paid()
                    ? assessment(Reason.RESTAURANT_ACCEPTANCE_PENDING,
                    "Payment is confirmed. The restaurant has not accepted the order yet.", age)
                    : assessment(Reason.PAYMENT_PENDING,
                    "Payment confirmation has not been recorded for this order.", age);
            case ACCEPTED -> assessment(Reason.PREPARATION_PENDING,
                    "The restaurant has accepted the order and has not marked it ready yet.", age);
            case READY -> {
                if (snapshot.riderId() == null) {
                    if (snapshot.liveOffer()) {
                        yield assessment(Reason.RIDER_ACCEPTANCE_PENDING,
                                "The food is ready. A rider offer is open, but no rider has accepted it yet.", age);
                    }
                    String explanation = "The food is ready and is waiting for a rider assignment.";
                    if (snapshot.expiredOffers() > 0) {
                        explanation += " At least one earlier rider offer expired.";
                    }
                    yield assessment(Reason.RIDER_ASSIGNMENT_PENDING, explanation, age);
                }
                yield deliveryStage(snapshot, Reason.PICKUP_PENDING,
                        "A rider is assigned. The order has not been marked picked up yet.", age);
            }
            case PICKED_UP -> deliveryStage(snapshot, Reason.DELIVERY_IN_PROGRESS,
                    "The order has been picked up and has not been marked delivered yet.", age);
        };
    }

    private Assessment deliveryStage(SupportSnapshot snapshot, Reason stage, String explanation, long age) {
        return switch (snapshot.locationStatus()) {
            case OFFLINE -> assessment(Reason.RIDER_LOCATION_STALE,
                    "The assigned rider has no fresh location. Their current position cannot be confirmed.", age);
            case UNAVAILABLE -> assessment(Reason.LOCATION_UNAVAILABLE,
                    "The location store could not provide the assigned rider's position.", age);
            default -> assessment(stage, explanation, age);
        };
    }

    private Assessment assessment(Reason reason, String explanation, long age) {
        // The schema has no promised delivery time, so stage age cannot prove lateness.
        return new Assessment(reason, explanation, age, Lateness.UNKNOWN);
    }

    public enum Reason {
        PAYMENT_PENDING,
        RESTAURANT_ACCEPTANCE_PENDING,
        PREPARATION_PENDING,
        RIDER_ACCEPTANCE_PENDING,
        RIDER_ASSIGNMENT_PENDING,
        PICKUP_PENDING,
        DELIVERY_IN_PROGRESS,
        RIDER_LOCATION_STALE,
        LOCATION_UNAVAILABLE,
        COMPLETED,
        CANCELLED
    }

    public enum Lateness {UNKNOWN}

    public record Assessment(
            Reason reason,
            String explanation,
            @JsonProperty("age_in_status_seconds") long ageInStatusSeconds,
            Lateness lateness
    ) {
    }
}
