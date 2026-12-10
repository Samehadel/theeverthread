package com.theeverthread.foundation.internal.http;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(com.theeverthread.knowledge.api.exception.KnowledgeException.class)
    ResponseEntity<ApiEnvelope<Void>> knowledge(
            com.theeverthread.knowledge.api.exception.KnowledgeException exception) {
        return ResponseEntity.status(exception.status())
                .body(ApiEnvelope.failure(exception.code(), exception.getMessage()));
    }

    @ExceptionHandler(com.theeverthread.identity.api.exception.IdentityException.class)
    ResponseEntity<ApiEnvelope<Void>> identity(
            com.theeverthread.identity.api.exception.IdentityException exception) {
        return ResponseEntity.status(exception.status())
                .body(ApiEnvelope.failure(exception.code(), exception.getMessage()));
    }

    @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class)
    ResponseEntity<ApiEnvelope<Void>> invalid(
            org.springframework.web.bind.MethodArgumentNotValidException exception) {
        var message =
                exception.getBindingResult().getFieldErrors().stream()
                        .map(error -> error.getField() + ": " + error.getDefaultMessage())
                        .distinct()
                        .sorted()
                        .collect(java.util.stream.Collectors.joining(" "));
        return ResponseEntity.badRequest().body(ApiEnvelope.failure("INVALID_REQUEST", message));
    }

    @ExceptionHandler(
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiEnvelope<Void>> invalidParameter(
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
                    exception) {
        return ResponseEntity.badRequest()
                .body(ApiEnvelope.failure("INVALID_REQUEST", "Invalid request parameter."));
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    ResponseEntity<ApiEnvelope<Void>> invalidBody(
            org.springframework.http.converter.HttpMessageNotReadableException exception) {
        return ResponseEntity.badRequest()
                .body(ApiEnvelope.failure("INVALID_REQUEST", "Invalid request body."));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ApiEnvelope<Void>> unavailable(DataAccessException exception) {
        LOG.warn("Database readiness check failed", exception);
        return ResponseEntity.status(503)
                .body(
                        ApiEnvelope.failure(
                                "SERVICE_UNAVAILABLE", "The service is temporarily unavailable."));
    }

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    void denied(org.springframework.security.access.AccessDeniedException exception) {
        // Let Spring Security's filter chain issue the response for the active credential type.
        throw exception;
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiEnvelope<Void>> handle(Exception exception) {
        int status = exception instanceof ErrorResponse error ? error.getStatusCode().value() : 500;
        String code =
                switch (status) {
                    case 400 -> "INVALID_REQUEST";
                    case 403 -> "ACCESS_DENIED";
                    case 404 -> "NOT_FOUND";
                    case 405 -> "METHOD_NOT_ALLOWED";
                    default -> status < 500 ? "INVALID_REQUEST" : "INTERNAL_ERROR";
                };
        if (status >= 500) LOG.error("Unhandled request failure", exception);
        return ResponseEntity.status(status)
                .body(
                        ApiEnvelope.failure(
                                code,
                                status >= 500
                                        ? "An unexpected error occurred."
                                        : "The request could not be processed."));
    }
}
