package com.prakhar.tomato.actor;

import com.prakhar.tomato.security.JwtService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class AdminBootstrapService {
    private final ActorRepository actors;
    private final JwtService tokens;

    public AdminBootstrapService(ActorRepository actors, JwtService tokens) {
        this.actors = actors;
        this.tokens = tokens;
    }

    @Transactional
    public AdminCredentials issueCredentials(UUID existingAdminId) {
        Actor admin;
        if (existingAdminId == null) {
            admin = actors.save(new Actor(ActorRole.ADMIN));
        } else {
            admin = actors.findById(existingAdminId)
                    .orElseThrow(() -> new IllegalArgumentException("Admin actor not found"));
            if (admin.getRole() != ActorRole.ADMIN) {
                throw new IllegalArgumentException("Actor must already have the ADMIN role");
            }
        }

        return new AdminCredentials(admin.getId(), tokens.issueToken(admin));
    }

    public record AdminCredentials(UUID id, String token) {
        @Override
        public String toString() {
            return "AdminCredentials[id=" + id + ", token=[redacted]]";
        }
    }
}
