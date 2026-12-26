package com.prakhar.tomato.dispatch;

import com.prakhar.tomato.orders.OrderRepository;
import com.prakhar.tomato.orders.OrderStatus;
import com.prakhar.tomato.orders.dto.OrderResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
class OfferAssignment {
    private final OrderRepository orders;
    private final RiderCapacity capacity;
    private final OfferRepository offers;
    private final DispatchQueue queue;

    OfferAssignment(OrderRepository orders, RiderCapacity capacity,
                    OfferRepository offers, DispatchQueue queue) {
        this.orders = orders;
        this.capacity = capacity;
        this.offers = offers;
        this.queue = queue;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderResponse assign(UUID orderId, UUID riderId, UUID offerId) {
        var order = orders.findOrderForUpdate(orderId).orElseThrow(OfferException::missing);
        // Re-read after waiting for cancellation, another acceptance or the worker.
        if (!orderId.equals(offers.openOrderId(riderId, offerId))) throw OfferException.missing();
        if (order.getStatus() != OrderStatus.READY || order.getAssignedRiderId() != null) {
            throw OfferException.conflict("OFFER_CLOSED", "The order is no longer available");
        }
        // This pending offer already occupies a place. Zero free places is valid here.
        if (capacity.lockAndCountFree(riderId) < 0) {
            throw OfferException.conflict("RIDER_AT_CAPACITY", "Rider capacity is exhausted");
        }
        offers.accept(orderId, riderId, offerId);
        order.assignRider(riderId);
        queue.finish(orderId);
        return OrderResponse.from(order);
    }
}
