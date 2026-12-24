package com.org.learning.payment.web;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.org.learning.payment.exception.PaymentNotFoundException;
import com.org.learning.payment.web.dto.PaymentRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.databind.exc.InvalidTypeIdException;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * Turns every error into a {@link ProblemDetail}. Must run before Spring Boot's own advice for
 * problem details, which answers the errors that aren't handled here, such as a wrong HTTP method.
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class PaymentControllerAdvice {

    /** Allowed discriminator values, derived from the @JsonSubTypes allow-list — single source of truth. */
    private static final String ALLOWED_TYPES = Arrays.stream(
                    PaymentRequest.class.getAnnotation(JsonSubTypes.class).value())
            .map(JsonSubTypes.Type::name)
            .collect(Collectors.joining(", "));

    /** A field breaks a rule of its subtype. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        var message = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .sorted()
                .collect(Collectors.joining(", "));
        log.warn("Validation failed: {}", message);
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, message);
    }

    /** The body can't be read: either its {@code type} is missing or unknown, or it isn't valid JSON for that type. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadable(HttpMessageNotReadableException ex) {
        if (ex.getCause() instanceof InvalidTypeIdException typeEx) {
            return handleInvalidTypeId(typeEx);
        }
        // only the kind of error: Jackson's message quotes the value, which may be a card number
        log.warn("Malformed request body: {}", ex.getMostSpecificCause().getClass().getSimpleName());
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Malformed request body");
    }

    private static ProblemDetail handleInvalidTypeId(InvalidTypeIdException ex) {
        var detail = ex.getTypeId() == null
                ? "Missing payment 'type'. Allowed types: %s".formatted(ALLOWED_TYPES)
                : "Unknown payment type '%s'. Allowed types: %s".formatted(ex.getTypeId(), ALLOWED_TYPES);
        // not the value: it is free text from the client, so it may hold a card number or a line break
        log.warn("Payment 'type' is {}", ex.getTypeId() == null ? "missing" : "unknown");
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
    }

    /** No payment with this id. */
    @ExceptionHandler(PaymentNotFoundException.class)
    public ProblemDetail handleNotFound(PaymentNotFoundException ex) {
        log.warn(ex.getMessage());
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }
}
