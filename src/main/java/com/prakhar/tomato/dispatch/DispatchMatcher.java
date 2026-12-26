package com.prakhar.tomato.dispatch;

import com.prakhar.tomato.orders.OrderRepository;
import com.prakhar.tomato.orders.OrderStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class DispatchMatcher {
    private final OrderRepository orders;
    private final DispatchQueue queue;
    private final OfferRepository offers;
    private final RiderCapacity capacity;

    public DispatchMatcher(OrderRepository orders, DispatchQueue queue, OfferRepository offers,
                           RiderCapacity capacity) {
        this.orders = orders;
        this.queue = queue;
        this.offers = offers;
        this.capacity = capacity;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void match(DispatchClaim claim, List<UUID> onlineRiders) {
        var order = orders.findOrderForUpdate(claim.orderId()).orElseThrow();
        if (!queue.lockClaim(claim)) return; // cancelled, completed, or reclaimed
        UUID id = order.getId();
        if (order.getStatus() != OrderStatus.READY || order.getAssignedRiderId() != null) {
            queue.cancel(id);
            return;
        }

        offers.expire(id);
        if (offers.pending(id)) {
            queue.waitForOffer(id);
            return;
        }

        var candidate = capacity.choose(id, onlineRiders);
        if (candidate.isEmpty() || capacity.lockAndCountFree(candidate.get()) < 1) {
            queue.retry(claim);
            return;
        }
        offers.create(id, candidate.get());
        queue.waitForOffer(id);
    }
}
