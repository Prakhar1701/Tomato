package com.prakhar.tomato.actor;

import com.prakhar.tomato.actor.dto.ActorResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/actors")
public class ActorController {

    private final ActorService actorService;

    public ActorController(ActorService actorService) {
        this.actorService = actorService;
    }

    @GetMapping("/{actorId}")
    public ActorResponse getActor(
            @PathVariable UUID actorId
    ) {
        return actorService.getActor(actorId);
    }
}
