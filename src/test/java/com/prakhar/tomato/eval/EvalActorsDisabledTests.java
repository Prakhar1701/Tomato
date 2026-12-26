package com.prakhar.tomato.eval;

import com.prakhar.tomato.actor.ActorRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "EVAL_ENABLED=false")
@AutoConfigureMockMvc
@Transactional
class EvalActorsDisabledTests {
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ActorRepository actors;

    @Test
    void returns404WithoutAuthenticationWhenDisabled() throws Exception {
        long before = actors.count();
        mvc.perform(post("/api/eval/actors").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"riders":1,"restaurants":1,"customers":1,
                                 "near":{"lat":28.6139,"lng":77.2090},"rider_capacity":2}
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        assertThat(actors.count()).isEqualTo(before);
    }

    @Test
    void disabledEndpointDoesNotValidateOrCreate() throws Exception {
        long before = actors.count();
        mvc.perform(post("/api/eval/actors").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isNotFound());
        assertThat(actors.count()).isEqualTo(before);
    }

    @Test
    void otherEndpointsRemainProtected() throws Exception {
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }
}
