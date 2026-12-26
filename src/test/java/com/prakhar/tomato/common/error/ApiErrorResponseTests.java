package com.prakhar.tomato.common.error;

import com.prakhar.tomato.actor.Actor;
import com.prakhar.tomato.actor.ActorRepository;
import com.prakhar.tomato.actor.ActorRole;
import com.prakhar.tomato.eval.dto.EvalActorsRequest;
import com.prakhar.tomato.security.JwtService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(ApiErrorResponseTests.TestEndpoints.class)
class ApiErrorResponseTests {
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ActorRepository actors;
    @Autowired
    private JwtService tokens;

    private String token(ActorRole role) {
        return tokens.issueToken(actors.saveAndFlush(new Actor(role)));
    }

    private void expectError(ResultActions result, int statusCode, String code) throws Exception {
        result.andExpect(status().is(statusCode))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error.code").value(code))
                .andExpect(jsonPath("$.error.message", not(emptyOrNullString())))
                .andExpect(jsonPath("$.error.fields").isArray())
                .andExpect(jsonPath("$.error.request_id", not(emptyOrNullString())))
                .andExpect(header().exists("X-Request-Id"));
    }

    @Test
    void missingAuthentication() throws Exception {
        ResultActions result = mvc.perform(get("/api/auth/me"));
        expectError(result, 401, "UNAUTHORIZED");
        result.andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")));
    }

    @Test
    void invalidToken() throws Exception {
        expectError(mvc.perform(get("/api/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token")), 401, "UNAUTHORIZED");
    }

    @Test
    void forbiddenActor() throws Exception {
        Actor target = actors.saveAndFlush(new Actor(ActorRole.CUSTOMER));
        expectError(mvc.perform(get("/api/actors/{id}", target.getId())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.CUSTOMER))), 403, "FORBIDDEN");
    }

    @Test
    void missingActor() throws Exception {
        expectError(mvc.perform(get("/api/actors/{id}", UUID.randomUUID())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.ADMIN))), 404, "NOT_FOUND");
    }

    @Test
    void invalidUuid() throws Exception {
        expectError(mvc.perform(get("/api/actors/not-a-uuid")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.ADMIN))), 400, "BAD_REQUEST");
    }

    @Test
    void malformedJson() throws Exception {
        expectError(mvc.perform(post("/api/test/validate-actors")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.CUSTOMER))
                .contentType(MediaType.APPLICATION_JSON).content("{")), 400, "BAD_REQUEST");
    }

    @Test
    void validRequest() throws Exception {
        mvc.perform(post("/api/test/validate-actors")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.CUSTOMER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"riders":1,"restaurants":1,"customers":1,
                                 "near":{"lat":28.6139,"lng":77.2090},"rider_capacity":2}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rider_capacity").value(2));
    }

    @Test
    void invalidRequest() throws Exception {
        ResultActions result = mvc.perform(post("/api/test/validate-actors")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.CUSTOMER))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"riders":-1,"restaurants":0,"customers":1,
                         "near":{"lat":91,"lng":77},"rider_capacity":0}
                        """));
        expectError(result, 400, "VALIDATION_ERROR");
        result.andExpect(jsonPath("$.error.fields[*].field",
                hasItems("riders", "near.lat", "riderCapacity")));
    }

    @Test
    void missingRequestFields() throws Exception {
        ResultActions result = mvc.perform(post("/api/test/validate-actors")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.CUSTOMER))
                .contentType(MediaType.APPLICATION_JSON).content("{}"));
        expectError(result, 400, "VALIDATION_ERROR");
        result.andExpect(jsonPath("$.error.fields[*].field",
                hasItems("riders", "restaurants", "customers", "near", "riderCapacity")));
    }

    @Test
    void unknownRoute() throws Exception {
        expectError(mvc.perform(get("/api/no-such-route")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.CUSTOMER))), 404, "NOT_FOUND");
    }

    @Test
    void unsupportedMethod() throws Exception {
        ResultActions result = mvc.perform(post("/api/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.CUSTOMER)));
        expectError(result, 405, "METHOD_NOT_ALLOWED");
        result.andExpect(header().string(HttpHeaders.ALLOW, containsString("GET")));
    }

    @Test
    void unsupportedMediaType() throws Exception {
        expectError(mvc.perform(post("/api/test/validate-actors")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.CUSTOMER))
                .contentType(MediaType.TEXT_PLAIN).content("text")), 415, "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void unexpectedFailure() throws Exception {
        ResultActions result = mvc.perform(get("/api/test/failure")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.CUSTOMER)));
        expectError(result, 500, "INTERNAL_ERROR");
        result.andExpect(content().string(not(containsString("internal-test-detail"))));
    }

    @Test
    void preservesFrameworkServerStatus() throws Exception {
        ResultActions result = mvc.perform(get("/api/test/unavailable")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.CUSTOMER)));
        expectError(result, 503, "INTERNAL_ERROR");
        result.andExpect(content().string(not(containsString("internal-test-detail"))));
    }

    @Test
    void methodParameterValidation() throws Exception {
        expectError(mvc.perform(get("/api/test/query").param("count", "0")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ActorRole.CUSTOMER))), 400, "VALIDATION_ERROR");
    }

    @TestConfiguration(proxyBeanMethods = false)
    @RestController
    static class TestEndpoints {
        @PostMapping(path = "/api/test/validate-actors", consumes = MediaType.APPLICATION_JSON_VALUE)
        public EvalActorsRequest validate(@Valid @RequestBody EvalActorsRequest request) {
            return request;
        }

        @GetMapping("/api/test/failure")
        public void failure() {
            throw new IllegalStateException("internal-test-detail");
        }

        @GetMapping("/api/test/unavailable")
        public void unavailable() {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "internal-test-detail");
        }

        @GetMapping("/api/test/query")
        public int query(@RequestParam("count") @Min(1) int count) {
            return count;
        }
    }
}
