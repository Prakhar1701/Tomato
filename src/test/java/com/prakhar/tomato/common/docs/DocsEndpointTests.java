package com.prakhar.tomato.common.docs;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"EVAL_ENABLED=true", "app.admin-bootstrap.enabled=false"})
@AutoConfigureMockMvc
class DocsEndpointTests {
    @Autowired
    private MockMvc mvc;

    @Test
    void docsLoadsSwaggerUiAssetsAndConfigurationWithoutJwt() throws Exception {
        var redirect = mvc.perform(get("/docs"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string(HttpHeaders.LOCATION, containsString("/swagger-ui/index.html")))
                .andReturn();

        mvc.perform(get(redirect.getResponse().getHeader(HttpHeaders.LOCATION)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("Swagger UI")));
        mvc.perform(get("/swagger-ui/swagger-ui.css")).andExpect(status().isOk());
        mvc.perform(get("/swagger-ui/swagger-ui-bundle.js")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs/swagger-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("/v3/api-docs"));
    }

    @Test
    void openApiDescribesJwtAndProtectedEndpointsWithoutJwt() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.openapi").exists())
                .andExpect(jsonPath("$.info.title").value("Tomato Live API"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.type").value("http"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/auth/me'].get").exists())
                .andExpect(jsonPath("$.paths['/api/auth/me'].get.parameters").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/auth/me'].get.responses['401'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/ApiError"))
                .andExpect(jsonPath("$.paths['/api/actors/{actorId}'].get").exists());
    }

    @Test
    void evaluatorIsDocumentedAsPublicWithExactWireFieldNames() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/eval/actors'].post.security").isArray())
                .andExpect(jsonPath("$.paths['/api/eval/actors'].post.security").isEmpty())
                .andExpect(jsonPath("$.paths['/api/eval/actors'].post.responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/EvalActorsResponse"))
                .andExpect(jsonPath("$.components.schemas.EvalActorsRequest.properties.rider_capacity").exists())
                .andExpect(jsonPath("$.components.schemas.EvalActorsRequest.properties.riderCapacity").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.EvalActorsResponse.properties.riders").exists())
                .andExpect(jsonPath("$.components.schemas.EvalActorsResponse.properties.restaurants").exists())
                .andExpect(jsonPath("$.components.schemas.EvalActorsResponse.properties.customers").exists());
    }

    @Test
    void protectedApisStillRejectRequestsWithoutJwt() throws Exception {
        mvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }
}
