package com.prakhar.tomato.eval;

import com.prakhar.tomato.common.error.ApiError;
import com.prakhar.tomato.eval.dto.EvalActorsRequest;
import com.prakhar.tomato.eval.dto.EvalActorsResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/eval")
@ConditionalOnProperty(prefix = "app.eval", name = "enabled", havingValue = "true")
@Tag(name = "Evaluator", description = "Test actor provisioning, available only when EVAL_ENABLED=true")
public class EvalActorsController {
    private final EvalActorsService service;

    public EvalActorsController(EvalActorsService service) {
        this.service = service;
    }

    @Operation(summary = "Provision evaluator actors", description = "Creates riders, restaurants and customers and issues their JWTs. "
            + "Counts may be zero. Coordinates initialize rider profiles and restaurant positions. "
            + "When EVAL_ENABLED is false or absent, this endpoint returns 404 and is omitted from the OpenAPI document.")
    @SecurityRequirements
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Actor IDs, JWTs and rider capacities"),
            @ApiResponse(responseCode = "400", description = "Malformed JSON or request validation failure",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "500", description = "Provisioning failed; database writes are rolled back",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    })
    @PostMapping(path = "/actors", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public EvalActorsResponse create(@Valid @RequestBody EvalActorsRequest request) {
        return service.create(request);
    }
}
