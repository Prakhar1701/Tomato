package com.prakhar.tomato.common.error;

import com.prakhar.tomato.actor.ActorNotFoundException;
import com.prakhar.tomato.dispatch.OfferException;
import com.prakhar.tomato.orders.IdempotencyConflictException;
import com.prakhar.tomato.orders.OrderNotFoundException;
import com.prakhar.tomato.orders.OrderStateConflictException;
import com.prakhar.tomato.payments.PaymentWebhookException;
import com.prakhar.tomato.restaurants.RestaurantNotFoundException;
import com.prakhar.tomato.riders.RiderNotFoundException;
import com.prakhar.tomato.riders.location.RiderLocationException;
import com.prakhar.tomato.support.SupportException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;
import java.util.Objects;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ActorNotFoundException.class)
    ResponseEntity<ApiError> actorMissing(ActorNotFoundException exception) {
        return respond(HttpStatus.NOT_FOUND, ApiError.of("NOT_FOUND", "Actor not found"));
    }

    @ExceptionHandler(OrderNotFoundException.class)
    ResponseEntity<ApiError> orderMissing(OrderNotFoundException exception) {
        return respond(HttpStatus.NOT_FOUND, ApiError.of("NOT_FOUND", "Order not found"));
    }

    @ExceptionHandler(RestaurantNotFoundException.class)
    ResponseEntity<ApiError> restaurantMissing(RestaurantNotFoundException exception) {
        return respond(HttpStatus.NOT_FOUND, ApiError.of("NOT_FOUND", "Restaurant not found"));
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    ResponseEntity<ApiError> idempotencyConflict(IdempotencyConflictException exception) {
        return respond(HttpStatus.CONFLICT,
                ApiError.of("IDEMPOTENCY_CONFLICT", exception.getMessage()));
    }

    @ExceptionHandler(OrderStateConflictException.class)
    ResponseEntity<ApiError> orderStateConflict(OrderStateConflictException exception) {
        return respond(HttpStatus.CONFLICT, ApiError.of(exception.getCode(), exception.getMessage()));
    }

    @ExceptionHandler(PaymentWebhookException.class)
    ResponseEntity<ApiError> paymentWebhookFailure(PaymentWebhookException exception) {
        return respond(exception.getStatus(),
                ApiError.of(exception.getCode(), exception.getMessage(), exception.getFields()));
    }

    @ExceptionHandler(OfferException.class)
    ResponseEntity<ApiError> offerFailure(OfferException exception) {
        return respond(exception.getStatus(), ApiError.of(exception.getCode(), exception.getMessage()));
    }

    @ExceptionHandler(RiderNotFoundException.class)
    ResponseEntity<ApiError> riderMissing(RiderNotFoundException exception) {
        return respond(HttpStatus.NOT_FOUND, ApiError.of("NOT_FOUND", "Rider not found"));
    }

    @ExceptionHandler(RiderLocationException.class)
    ResponseEntity<ApiError> riderLocationFailure(RiderLocationException exception) {
        ApiError error = ApiError.of(exception.getCode(), exception.getMessage());
        if (exception.getStatus().is5xxServerError()) {
            log.error("API error {}", error.error().requestId(), exception);
        }
        return respond(exception.getStatus(), error);
    }

    @ExceptionHandler(SupportException.class)
    ResponseEntity<ApiError> supportFailure(SupportException exception) {
        return respond(exception.getStatus(), ApiError.of(exception.getCode(), exception.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiError> forbidden(AccessDeniedException exception) {
        return respond(HttpStatus.FORBIDDEN, ApiError.forbidden());
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ApiError> unauthorized(AuthenticationException exception) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return respond(HttpStatus.UNAUTHORIZED, headers, ApiError.unauthorized());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiError> invalidBody(MethodArgumentNotValidException exception) {
        var fields = exception.getBindingResult().getAllErrors().stream()
                .map(error -> new ApiError.FieldViolation(
                        error instanceof FieldError field ? field.getField() : "request",
                        Objects.requireNonNullElse(error.getDefaultMessage(), "Invalid value")))
                .toList();
        return respond(HttpStatus.BAD_REQUEST,
                ApiError.of("VALIDATION_ERROR", "Request validation failed", fields));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ApiError> invalidParameter(HandlerMethodValidationException exception) {
        if (exception.isForReturnValue()) {
            return unexpected(exception);
        }
        var fields = exception.getParameterValidationResults().stream()
                .flatMap(result -> {
                    if (result instanceof ParameterErrors errors) {
                        return errors.getAllErrors().stream().map(error -> new ApiError.FieldViolation(
                                error instanceof FieldError field ? field.getField() : "request",
                                Objects.requireNonNullElse(error.getDefaultMessage(), "Invalid value")));
                    }
                    return result.getResolvableErrors().stream().map(error -> new ApiError.FieldViolation(
                            Objects.requireNonNullElse(result.getMethodParameter().getParameterName(), "request"),
                            Objects.requireNonNullElse(error.getDefaultMessage(), "Invalid value")));
                })
                .toList();
        return respond(HttpStatus.BAD_REQUEST,
                ApiError.of("VALIDATION_ERROR", "Request validation failed", fields));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiError> invalidType(MethodArgumentTypeMismatchException exception) {
        return respond(HttpStatus.BAD_REQUEST,
                ApiError.of("BAD_REQUEST", "Invalid request parameter",
                        List.of(new ApiError.FieldViolation(exception.getName(), "Invalid value"))));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> malformedBody(HttpMessageNotReadableException exception) {
        return respond(HttpStatus.BAD_REQUEST,
                ApiError.of("BAD_REQUEST", "Malformed or missing JSON request body"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> other(Exception exception) {
        if (exception instanceof ErrorResponse frameworkError) {
            HttpStatusCode status = frameworkError.getStatusCode();
            if (status.is5xxServerError()) {
                ApiError error = ApiError.of("INTERNAL_ERROR", "An unexpected server error occurred");
                log.error("API error {}", error.error().requestId(), exception);
                return respond(status, frameworkError.getHeaders(), error);
            }
            String code = switch (status.value()) {
                case 400 -> "BAD_REQUEST";
                case 404 -> "NOT_FOUND";
                case 405 -> "METHOD_NOT_ALLOWED";
                case 406 -> "NOT_ACCEPTABLE";
                case 409 -> "CONFLICT";
                case 415 -> "UNSUPPORTED_MEDIA_TYPE";
                default -> "HTTP_ERROR";
            };
            HttpStatus known = HttpStatus.resolve(status.value());
            String message = known == null ? "Request could not be processed" : known.getReasonPhrase();
            return respond(status, frameworkError.getHeaders(), ApiError.of(code, message));
        }
        return unexpected(exception);
    }

    private ResponseEntity<ApiError> unexpected(Exception exception) {
        ApiError error = ApiError.of("INTERNAL_ERROR", "An unexpected server error occurred");
        log.error("API error {}", error.error().requestId(), exception);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, error);
    }

    private ResponseEntity<ApiError> respond(HttpStatusCode status, ApiError error) {
        return respond(status, new HttpHeaders(), error);
    }

    private ResponseEntity<ApiError> respond(HttpStatusCode status, HttpHeaders headers, ApiError error) {
        return ResponseEntity.status(status).headers(headers)
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Request-Id", error.error().requestId())
                .body(error);
    }
}
