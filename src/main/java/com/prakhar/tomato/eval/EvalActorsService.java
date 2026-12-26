package com.prakhar.tomato.eval;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.actor.ActorService;
import com.prakhar.tomato.eval.dto.EvalActorsRequest;
import com.prakhar.tomato.eval.dto.EvalActorsResponse;
import com.prakhar.tomato.restaurants.RestaurantService;
import com.prakhar.tomato.riders.RiderService;
import com.prakhar.tomato.security.JwtService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;

@Service
@ConditionalOnProperty(prefix = "app.eval", name = "enabled", havingValue = "true")
public class EvalActorsService {
    private final ActorService actors;
    private final RiderService riders;
    private final RestaurantService restaurants;
    private final JwtService tokens;

    public EvalActorsService(ActorService actors, RiderService riders,
                             RestaurantService restaurants, JwtService tokens) {
        this.actors = actors;
        this.riders = riders;
        this.restaurants = restaurants;
        this.tokens = tokens;
    }

    @Transactional
    public EvalActorsResponse create(EvalActorsRequest request) {
        double latitude = request.near().lat().doubleValue();
        double longitude = request.near().lng().doubleValue();
        var riderResults = new ArrayList<EvalActorsResponse.RiderActor>();
        var restaurantResults = new ArrayList<EvalActorsResponse.ActorToken>();
        var customerResults = new ArrayList<EvalActorsResponse.ActorToken>();

        for (int i = 0; i < request.riders(); i++) {
            Actor actor = actors.createForProvisioning(ActorRole.RIDER);
            var profile = riders.createProfile(actor, request.riderCapacity(), latitude, longitude);
            riderResults.add(new EvalActorsResponse.RiderActor(
                    actor.getId(), tokens.issueToken(actor), profile.getCapacity()));
        }
        for (int i = 0; i < request.restaurants(); i++) {
            Actor actor = actors.createForProvisioning(ActorRole.RESTAURANT);
            restaurants.createProfile(actor, latitude, longitude);
            restaurantResults.add(new EvalActorsResponse.ActorToken(
                    actor.getId(), tokens.issueToken(actor)));
        }
        for (int i = 0; i < request.customers(); i++) {
            Actor actor = actors.createForProvisioning(ActorRole.CUSTOMER);
            customerResults.add(new EvalActorsResponse.ActorToken(
                    actor.getId(), tokens.issueToken(actor)));
        }
        return new EvalActorsResponse(riderResults, restaurantResults, customerResults);
    }
}
