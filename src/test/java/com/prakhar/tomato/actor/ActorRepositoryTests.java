package com.prakhar.tomato.actor;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class ActorRepositoryTests {

    @Autowired
    private ActorRepository actorRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @ParameterizedTest
    @EnumSource(ActorRole.class)
    void savesAndReloadsActorForEachRole(ActorRole role) {
        Actor saved = actorRepository.saveAndFlush(new Actor(role));
        UUID actorId = saved.getId();

        entityManager.clear();

        Actor reloaded = actorRepository.findById(actorId).orElseThrow();

        assertThat(reloaded.getId()).isEqualTo(actorId);
        assertThat(reloaded.getRole()).isEqualTo(role);
        assertThat(reloaded.getCreatedAt()).isNotNull();
    }
}
