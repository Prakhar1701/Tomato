package com.prakhar.tomato.bootstrap;

import com.prakhar.tomato.actor.AdminBootstrapService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "app.admin-bootstrap.enabled=false")
class AdminCliContextTests {
    @Autowired
    private ApplicationContext context;

    @Test
    void startsWithoutHttpServerOrHttpSecurityFilterChain() {
        assertThat(context).isNotInstanceOf(WebApplicationContext.class);
        assertThat(context.getBeansOfType(SecurityFilterChain.class)).isEmpty();
        assertThat(context.getBeansOfType(AdminBootstrapService.class)).hasSize(1);
        assertThat(context.getBeansOfType(AdminBootstrapRunner.class)).isEmpty();
    }
}
