package com.prakhar.tomato.actor;

import com.prakhar.tomato.actor.dto.ActorResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class ActorService {
    private final ActorRepository actorRepository;

    public ActorService(ActorRepository actorRepository) {
        this.actorRepository = actorRepository;
    }

    @PreAuthorize("hasRole('ADMIN') or #actorId.toString() == authentication.name")
    @Transactional(readOnly = true)
    public ActorResponse getActor(UUID actorId) {
        Actor actor = actorRepository.findById(actorId)
                .orElseThrow(ActorNotFoundException::new);
        return ActorResponse.from(actor);
    }

    @Transactional
    public Actor createForProvisioning(ActorRole role) {
        return actorRepository.save(new Actor(role));
    }
}
