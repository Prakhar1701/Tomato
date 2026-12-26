package com.prakhar.tomato.bootstrap;

import com.prakhar.tomato.actor.AdminBootstrapService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

@Component
@ConditionalOnProperty(prefix = "app.admin-bootstrap", name = "enabled", havingValue = "true")
public class AdminBootstrapRunner implements ApplicationRunner {
    private final AdminBootstrapService admins;
    private final ConfigurableApplicationContext context;

    public AdminBootstrapRunner(AdminBootstrapService admins,
                                ConfigurableApplicationContext context) {
        this.admins = admins;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (context instanceof WebApplicationContext) {
            throw new IllegalStateException(
                    "Admin bootstrap requires --spring.main.web-application-type=none");
        }

        UUID existingAdminId = parseAdminId(args);
        var credentials = admins.issueCredentials(existingAdminId);

        System.out.println("ADMIN_ID=" + credentials.id());
        System.out.println("ADMIN_TOKEN=" + credentials.token());

        context.close();
    }

    private UUID parseAdminId(ApplicationArguments args) {
        if (!args.containsOption("admin-id")) {
            return null;
        }

        var values = args.getOptionValues("admin-id");
        if (values == null || values.size() != 1) {
            throw new IllegalArgumentException("Supply exactly one --admin-id=<UUID>");
        }

        String value = values.getFirst();
        try {
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) {
                throw new IllegalArgumentException();
            }
            return id;
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("admin-id must be a full UUID");
        }
    }
}
