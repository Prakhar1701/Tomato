package com.prakhar.tomato.dispatch;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRole;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.json.JsonCompareMode;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.dispatch.worker-enabled=false")
@AutoConfigureMockMvc
class DispatchIntegrationTests extends DispatchTestSupport {
    @Test
    void readyOnlyEnqueuesThenWorkerReservesNearestAndRiderCanDeliver() throws Exception {
        ping(far, 28.622);
        ping(near, 28.614);
        UUID order = ready();
        assertThat(count("dispatch_jobs WHERE processed_at IS NULL")).isOne();
        assertThat(count("rider_offers")).isZero();
        assertThat(worker.runOnce()).isTrue();
        assertThat(worker.runOnce()).isFalse();
        UUID id = offer(near);
        assertThat(count("rider_offers WHERE expires_at - offered_at = INTERVAL '30 seconds'")).isOne();
        list(near).andExpect(status().isOk()).andExpect(content().json("""
                {"offers":[{"offer_id":"%s","order_id":"%s"}]}
                """.formatted(id, order), JsonCompareMode.STRICT));
        list(far).andExpect(content().json("{\"offers\":[]}", JsonCompareMode.STRICT));
        mvc.perform(get("/api/orders/{id}", order).header("Authorization", bearer(near)))
                .andExpect(status().isForbidden());
        accept(near, id).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(order.toString())).andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.total").value(250.0))
                .andExpect(jsonPath("$.assigned_rider_id").value(near.getId().toString()));
        assertThat(count("dispatch_jobs WHERE processed_at IS NOT NULL")).isOne();
        assertThat(offers.list(near.getId())).isEmpty();
        mvc.perform(get("/api/orders/{id}", order).header("Authorization", bearer(near)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/orders/{id}", order).header("Authorization", bearer(far)))
                .andExpect(status().isForbidden());
        change(far, order, "PICKED_UP").andExpect(status().isNotFound());
        change(near, order, "PICKED_UP").andExpect(status().isOk());
        change(near, order, "DELIVERED").andExpect(status().isOk());
    }

    @Test
    void timeoutRejectsLateAcceptanceBeforeAndAfterOfferingToNextRider() throws Exception {
        ping(near, 28.614);
        ping(far, 28.622);
        UUID order = ready();
        worker.runOnce();
        UUID old = offer(near);
        expire(order);
        list(near).andExpect(jsonPath("$.offers").isEmpty());
        accept(near, old).andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("OFFER_EXPIRED"));
        worker.runOnce();
        UUID next = offer(far);
        assertThat(count("rider_offers WHERE state='EXPIRED'")).isOne();
        accept(near, old).andExpect(status().isConflict());
        accept(far, next).andExpect(status().isOk());
        assertThat(orders.findById(order).orElseThrow().getAssignedRiderId()).isEqualTo(far.getId());
    }

    @Test
    void noEligibleRiderDefersJobAndADistantOrUnpingedRiderIsIgnored() throws Exception {
        ping(far, 28.80);
        UUID order = ready();
        assertThat(worker.runOnce()).isTrue();
        assertThat(count("rider_offers")).isZero();
        assertThat(count("dispatch_jobs WHERE processed_at IS NULL AND claim_token IS NULL")).isOne();
        ping(near, 28.614);
        due(order);
        worker.runOnce();
        assertThat(offer(near)).isNotNull();
    }

    @Test
    void pendingAndAcceptedWorkUseCapacityUntilDelivery() throws Exception {
        ping(near, 28.614);
        UUID first = ready();
        worker.runOnce();
        UUID offer = offer(near);
        UUID waiting = ready();
        worker.runOnce();
        assertThat(count("rider_offers")).isOne();
        accept(near, offer).andExpect(status().isOk());
        due(waiting);
        worker.runOnce();
        assertThat(offers.list(near.getId())).isEmpty();
        change(near, first, "PICKED_UP").andExpect(status().isOk());
        due(waiting);
        worker.runOnce();
        assertThat(offers.list(near.getId())).isEmpty();
        change(near, first, "DELIVERED").andExpect(status().isOk());
        due(waiting);
        worker.runOnce();
        assertThat(offers.list(near.getId()).getFirst().orderId()).isEqualTo(waiting);
    }

    @Test
    void fullNearestRiderIsSkippedInFavorOfFartherFreeRider() throws Exception {
        ping(near, 28.614);
        ping(far, 28.622);
        ready();
        worker.runOnce();
        UUID second = ready();
        worker.runOnce();
        assertThat(offers.list(far.getId()).getFirst().orderId()).isEqualTo(second);
    }

    @Test
    void cancellationClosesOffersAndFreesTheSlotImmediately() throws Exception {
        ping(near, 28.614);
        UUID first = ready();
        worker.runOnce();
        UUID old = offer(near);
        change(restaurant, first, "CANCELLED").andExpect(status().isOk());
        assertThat(count("dispatch_jobs WHERE processed_at IS NULL")).isZero();
        assertThat(count("rider_offers WHERE state='CANCELLED'")).isOne();
        accept(near, old).andExpect(status().isConflict());
        ready();
        worker.runOnce();
        assertThat(offer(near)).isNotEqualTo(old);
    }

    @Test
    void staleWorkerCannotUndoCancellationOrOverwriteANewerClaim() throws Exception {
        UUID order = ready();
        var abandoned = queue.claim().orElseThrow();
        assertThat(queue.claim()).isEmpty();
        due(order);
        var fresh = queue.claim().orElseThrow();
        matcher.match(abandoned, List.of(near.getId()));
        queue.retry(abandoned);
        assertThat(count("rider_offers")).isZero();
        assertThat(count("dispatch_jobs WHERE claim_token=?", fresh.token())).isOne();
        change(restaurant, order, "CANCELLED").andExpect(status().isOk());
        matcher.match(fresh, List.of(far.getId()));
        assertThat(count("rider_offers")).isZero();
        assertThat(queue.claim()).isEmpty();
    }

    @Test
    void offerOwnershipAndJwtAreEnforcedOnBothPaths() throws Exception {
        ping(near, 28.614);
        ready();
        worker.runOnce();
        UUID id = offer(near);
        String path = "/api/riders/{id}/offers";
        mvc.perform(get(path, near.getId())).andExpect(status().isUnauthorized());
        mvc.perform(post(path + "/{offerId}/accept", near.getId(), id)).andExpect(status().isUnauthorized());
        for (var actor : List.of(customer, restaurant, actors.saveAndFlush(
                new Actor(ActorRole.ADMIN)), far)) {
            mvc.perform(get(path, near.getId()).header("Authorization", bearer(actor)))
                    .andExpect(status().isForbidden());
            mvc.perform(post(path + "/{offerId}/accept", near.getId(), id).header("Authorization", bearer(actor)))
                    .andExpect(status().isForbidden());
        }
        accept(far, id).andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        accept(near, UUID.randomUUID()).andExpect(status().isNotFound());
        mvc.perform(post(path + "/bad-id/accept", near.getId()).header("Authorization", bearer(near)))
                .andExpect(status().isBadRequest());
        assertThat(count("orders WHERE assigned_rider_id IS NOT NULL")).isZero();
    }

    @Test
    void offlineRiderMustPingAgainBeforeAccepting() throws Exception {
        ping(near, 28.614);
        ready();
        worker.runOnce();
        UUID id = offer(near);
        redis.opsForZSet().remove(keys.lastSeenKey(), near.getId().toString());
        accept(near, id).andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("RIDER_OFFLINE"));
        ping(near, 28.614);
        accept(near, id).andExpect(status().isOk());
    }

    @Test
    void databaseRejectsAnotherPendingOrAcceptedOfferForOneOrder() throws Exception {
        ping(near, 28.614);
        UUID order = ready();
        worker.runOnce();
        assertThatThrownBy(() -> offers.create(order, far.getId())).isInstanceOf(DataIntegrityViolationException.class);
        accept(near, offer(near)).andExpect(status().isOk());
        assertThatThrownBy(() -> offers.create(order, far.getId())).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void eightWorkersClaimOneOrderOnlyOnce() throws Exception {
        ping(near, 28.614);
        ready();
        var results = race(Collections.<Callable<Boolean>>nCopies(8, worker::runOnce));
        assertThat(Collections.frequency(results, true)).isOne();
        assertThat(count("rider_offers WHERE state='PENDING'")).isOne();
    }

    @Test
    void parallelOrdersAndAcceptancesRespectCapacityTwo() throws Exception {
        db.update("UPDATE rider_profiles SET capacity=2 WHERE actor_id=?", near.getId());
        ping(near, 28.614);
        for (int i = 0; i < 8; i++) ready();
        var attempts = race(Collections.<Callable<Boolean>>nCopies(8, worker::runOnce));
        assertThat(attempts).containsOnly(true);
        // Lock losers can defer a job for the next pass.
        db.update("UPDATE dispatch_jobs SET next_attempt_at=clock_timestamp() WHERE order_id NOT IN "
                + "(SELECT order_id FROM rider_offers)");
        for (int i = 0; i < 8 && count("rider_offers") < 2; i++) worker.runOnce();
        var open = offers.list(near.getId());
        assertThat(open).hasSize(2);
        assertThat(count("rider_offers")).isEqualTo(2);
        var results = race(open.stream().<Callable<Integer>>map(f ->
                () -> accept(near, f.offerId()).andReturn().getResponse().getStatus()).toList());
        assertThat(results).containsExactly(200, 200);
        assertThat(count("orders WHERE assigned_rider_id=?", near.getId())).isEqualTo(2);
        assertThat(count("dispatch_jobs WHERE processed_at IS NULL")).isEqualTo(6);
    }

    @Test
    void concurrentRetriesGetOneSuccessfulAcceptance() throws Exception {
        ping(near, 28.614);
        ready();
        worker.runOnce();
        UUID id = offer(near);
        var results = race(Collections.<Callable<Integer>>nCopies(8,
                () -> accept(near, id).andReturn().getResponse().getStatus()));
        assertThat(Collections.frequency(results, 200)).isOne();
        assertThat(Collections.frequency(results, 409)).isEqualTo(7);
        assertThat(count("rider_offers WHERE state='ACCEPTED'")).isOne();
        assertThat(count("orders WHERE assigned_rider_id=?", near.getId())).isOne();
    }

    @Test
    void expiredAndReplacementRidersRacingCannotBothWinTheOrder() throws Exception {
        ping(near, 28.614);
        ping(far, 28.622);
        UUID order = ready();
        worker.runOnce();
        UUID old = offer(near);
        expire(order);
        worker.runOnce();
        UUID next = offer(far);
        List<Integer> results = race(List.of(
                () -> accept(near, old).andReturn().getResponse().getStatus(),
                () -> accept(far, next).andReturn().getResponse().getStatus()));
        assertThat(results).containsExactly(409, 200);
        assertThat(count("rider_offers WHERE state='ACCEPTED'")).isOne();
        assertThat(orders.findById(order).orElseThrow().getAssignedRiderId()).isEqualTo(far.getId());
    }

    @Test
    void deadlineIsRecheckedAfterWaitingOnTheRiderLock() throws Exception {
        ping(near, 28.614);
        UUID order = ready();
        worker.runOnce();
        UUID id = offer(near);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var result = tx.execute(s -> {
                int pid = db.queryForObject("""
                        SELECT pg_backend_pid() FROM rider_profiles WHERE actor_id=? FOR UPDATE
                        """, Integer.class, near.getId());
                var response = pool.submit(() -> accept(near, id).andReturn().getResponse());
                // Wait until the real HTTP request reaches our lock, then advance the fixture deadline.
                await().atMost(8, TimeUnit.SECONDS).until(() -> Boolean.TRUE.equals(db.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                                       WHERE ? = ANY(pg_blocking_pids(pid)))
                        """, Boolean.class, pid)));
                expire(order);
                return response;
            });
            var reply = result.get(8, TimeUnit.SECONDS);
            assertThat(reply.getStatus()).isEqualTo(409);
            assertThat(reply.getContentAsString()).contains("OFFER_EXPIRED");
            assertThat(orders.findById(order).orElseThrow().getAssignedRiderId()).isNull();
        }
    }

    @Test
    void cancellationAndAcceptanceSerializeAndReleaseCapacity() throws Exception {
        ping(near, 28.614);
        UUID first = ready();
        worker.runOnce();
        UUID id = offer(near);
        List<Integer> results = race(List.of(
                () -> accept(near, id).andReturn().getResponse().getStatus(),
                () -> change(restaurant, first, "CANCELLED").andReturn().getResponse().getStatus()));
        assertThat(results.getFirst()).isIn(200, 409);
        assertThat(results.getLast()).isEqualTo(200);
        assertThat(count("orders WHERE status='CANCELLED'")).isOne();
        assertThat(count("rider_offers WHERE state='PENDING'")).isZero();
        assertThat(count("dispatch_jobs WHERE processed_at IS NULL")).isZero();
        UUID second = ready();
        worker.runOnce();
        assertThat(offers.list(near.getId()).getFirst().orderId()).isEqualTo(second);
    }

    @Test
    void transactionRollbackRestoresTheOriginalReservationAndJob() throws Exception {
        ping(near, 28.614);
        UUID order = ready();
        worker.runOnce();
        UUID id = offer(near);
        tx.executeWithoutResult(s -> {
            try {
                accept(near, id).andExpect(status().isOk());
                orders.flush();
                assertThat(count("rider_offers WHERE state='ACCEPTED'")).isOne();
                assertThat(count("orders WHERE assigned_rider_id IS NOT NULL")).isOne();
                assertThat(count("dispatch_jobs WHERE processed_at IS NOT NULL")).isOne();
                s.setRollbackOnly();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        assertThat(offer(near)).isEqualTo(id);
        assertThat(orders.findById(order).orElseThrow().getAssignedRiderId()).isNull();
        assertThat(count("dispatch_jobs WHERE processed_at IS NULL")).isOne();
    }

    @Test
    void redisOutageLeavesRetriableWork() throws Exception {
        UUID order = ready();
        redis.opsForValue().set(keys.geoKey(), "invalid-geo-type");
        assertThat(worker.runOnce()).isFalse();
        assertThat(count("rider_offers")).isZero();
        assertThat(count("dispatch_jobs WHERE processed_at IS NULL AND claim_token IS NULL")).isOne();
        redis.delete(keys.geoKey());
        ping(near, 28.614);
        due(order);
        worker.runOnce();
        assertThat(offer(near)).isNotNull();
    }

    @Test
    void openApiIncludesBothEvaluatorPaths() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/riders/{id}/offers'].get").exists())
                .andExpect(jsonPath("$.paths['/api/riders/{id}/offers/{offerId}/accept'].post").exists())
                .andExpect(jsonPath("$.components.schemas.Offer.properties.offer_id").exists())
                .andExpect(jsonPath("$.components.schemas.Offer.properties.order_id").exists());
    }
}
