package com.prakhar.tomato.dispatch;

import com.prakhar.tomato.dispatch.dto.RiderOffersResponse;
import com.prakhar.tomato.orders.dto.OrderResponse;
import com.prakhar.tomato.riders.RiderService;
import com.prakhar.tomato.riders.location.RiderLocationService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@PreAuthorize("hasRole('RIDER') and #riderId.toString() == authentication.name")
public class RiderOfferService {
    private final OfferRepository offers;
    private final RiderService riders;
    private final RiderLocationService locations;
    private final OfferAssignment assignment;

    public RiderOfferService(OfferRepository offers, RiderService riders,
                             RiderLocationService locations, OfferAssignment assignment) {
        this.offers = offers;
        this.riders = riders;
        this.locations = locations;
        this.assignment = assignment;
    }

    public RiderOffersResponse list(UUID riderId) {
        riders.requireExists(riderId);
        return new RiderOffersResponse(offers.list(riderId));
    }

    public OrderResponse accept(UUID riderId, UUID offerId) {
        UUID orderId = offers.openOrderId(riderId, offerId);
        if (locations.latest(riderId).isEmpty()) {
            throw OfferException.conflict("RIDER_OFFLINE", "Send a fresh location before accepting");
        }
        return assignment.assign(orderId, riderId, offerId);
    }
}
