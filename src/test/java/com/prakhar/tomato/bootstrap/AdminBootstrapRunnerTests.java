package com.prakhar.tomato.bootstrap;

import com.prakhar.tomato.actor.AdminBootstrapService;
import com.prakhar.tomato.actor.AdminBootstrapService.AdminCredentials;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.web.context.ConfigurableWebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(OutputCaptureExtension.class)
class AdminBootstrapRunnerTests {
    @Test
    void createsAdminPrintsCredentialsAndClosesContext(CapturedOutput output) {
        var admins = mock(AdminBootstrapService.class);
        var context = mock(ConfigurableApplicationContext.class);
        UUID id = UUID.randomUUID();
        when(admins.issueCredentials(null)).thenReturn(new AdminCredentials(id, "test-token"));

        new AdminBootstrapRunner(admins, context).run(new DefaultApplicationArguments());

        assertThat(output.getOut()).contains("ADMIN_ID=" + id, "ADMIN_TOKEN=test-token");
        verify(admins).issueCredentials(null);
        verify(context).close();
    }

    @Test
    void passesExistingAdminIdToService() {
        var admins = mock(AdminBootstrapService.class);
        var context = mock(ConfigurableApplicationContext.class);
        UUID id = UUID.randomUUID();
        when(admins.issueCredentials(id)).thenReturn(new AdminCredentials(id, "test-token"));

        new AdminBootstrapRunner(admins, context)
                .run(new DefaultApplicationArguments("--admin-id=" + id));

        verify(admins).issueCredentials(id);
        verify(context).close();
    }

    @Test
    void refusesWebServerModeBeforeProvisioning(CapturedOutput output) {
        var admins = mock(AdminBootstrapService.class);
        var webContext = mock(ConfigurableWebApplicationContext.class);

        assertThatThrownBy(() -> new AdminBootstrapRunner(admins, webContext)
                .run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("web-application-type=none");

        verifyNoInteractions(admins);
        assertThat(output.getOut()).doesNotContain("ADMIN_TOKEN=");
    }

    @Test
    void rejectsInvalidIdWithoutCreatingAnAdmin() {
        var admins = mock(AdminBootstrapService.class);
        var context = mock(ConfigurableApplicationContext.class);

        assertThatThrownBy(() -> new AdminBootstrapRunner(admins, context)
                .run(new DefaultApplicationArguments("--admin-id=not-a-uuid")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("admin-id must be a full UUID");

        verifyNoInteractions(admins);
    }

    @Test
    void rejectsAnIdOptionWithoutAValue() {
        var admins = mock(AdminBootstrapService.class);
        var context = mock(ConfigurableApplicationContext.class);

        assertThatThrownBy(() -> new AdminBootstrapRunner(admins, context)
                .run(new DefaultApplicationArguments("--admin-id")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Supply exactly one --admin-id=<UUID>");

        verifyNoInteractions(admins);
    }

    @Test
    void runnerIsAbsentByDefault() {
        runnerContext().run(context -> assertThat(context).doesNotHaveBean(AdminBootstrapRunner.class));
    }

    @Test
    void runnerIsAbsentWhenDisabled() {
        runnerContext().withPropertyValues("app.admin-bootstrap.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(AdminBootstrapRunner.class));
    }

    @Test
    void runnerIsAvailableOnlyWhenEnabled() {
        runnerContext().withPropertyValues("app.admin-bootstrap.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(AdminBootstrapRunner.class));
    }

    private ApplicationContextRunner runnerContext() {
        return new ApplicationContextRunner()
                .withBean(AdminBootstrapService.class, () -> mock(AdminBootstrapService.class))
                .withUserConfiguration(AdminBootstrapRunner.class);
    }
}
