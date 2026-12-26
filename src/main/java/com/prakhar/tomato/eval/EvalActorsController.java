package com.prakhar.tomato.eval;

import com.prakhar.tomato.eval.dto.EvalActorsRequest;
import com.prakhar.tomato.eval.dto.EvalActorsResponse;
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
public class EvalActorsController {
    private final EvalActorsService service;

    public EvalActorsController(EvalActorsService service) {
        this.service = service;
    }

    @PostMapping(path = "/actors", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public EvalActorsResponse create(@Valid @RequestBody EvalActorsRequest request) {
        return service.create(request);
    }
}
