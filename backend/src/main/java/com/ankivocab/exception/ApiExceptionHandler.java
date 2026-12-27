package com.ankivocab.exception;

import com.ankivocab.client.AiServiceException;
import com.ankivocab.client.AnkiException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.databind.exc.InvalidFormatException;

/** Turns every error into the same JSON shape: a ProblemDetail (RFC 9457, formerly RFC 7807). */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private static final Map<String, String> CONSTRAINT_MESSAGES = Map.of(
            "uq_users_email", "An account with this email already exists",
            "uq_collections_user_name", "You already have a collection with this name",
            "uq_decks_collection_name", "This collection already has a deck with this name",
            "uq_cards_user_deck_word", "This deck already has one of these words",
            "uq_cards_user_anki_note", "Another card already belongs to this card in Anki");

    /** One invalid input field. */
    public record FieldProblem(String field, String message) {
    }

    @ExceptionHandler
    ProblemDetail handle(NotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(ConflictException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(UnusableRequestException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(AiServiceException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(AnkiException e) {
        return ProblemDetail.forStatusAndDetail(
                e.isUnreachable() ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(OptimisticLockingFailureException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "This was changed by someone else in the meantime. Load it again and repeat your change");
    }

    @ExceptionHandler
    ProblemDetail handle(DataIntegrityViolationException e) {
        String constraint = e.getCause() instanceof ConstraintViolationException violation
                ? violation.getConstraintName() : null;
        String message = constraint == null ? null : CONSTRAINT_MESSAGES.get(constraint);
        if (message == null) {
            log.warn("Unexpected database constraint violation: {}", constraint, e);
            message = "The request conflicts with existing data";
        }
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, message);
    }

    /** No token, an invalid or expired token, or a failed login. */
    @ExceptionHandler
    ProblemDetail handle(AuthenticationException e) {
        String message = e instanceof BadCredentialsException
                ? e.getMessage() : "Log in and send a valid token";
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, message);
    }

    @ExceptionHandler
    ProblemDetail handle(AccessDeniedException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "You are not allowed to do this");
    }

    /** The last resort. The details go to the log and not to the client. */
    @ExceptionHandler
    ProblemDetail handle(Exception e) {
        log.error("Unexpected error", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong");
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldProblem> problems = e.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldProblem(error.getField(), error.getDefaultMessage()))
                .toList();
        return invalidInput(e, problems, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldProblem> problems = e.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> new FieldProblem(
                                // A FieldError is a field of the JSON body. The others are parameters.
                                error instanceof FieldError field ? field.getField()
                                        : result.getMethodParameter().getParameterName(),
                                error.getDefaultMessage())))
                .toList();
        return invalidInput(e, problems, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String detail = "The request body is missing or is not valid JSON";
        if (e.getCause() instanceof InvalidFormatException invalid) {
            String field = invalid.getPath().stream()
                    .map(part -> part.getPropertyName() == null ? "[" + part.getIndex() + "]" : part.getPropertyName())
                    .collect(Collectors.joining("."));
            detail = "The value of '" + field + "' is not valid";
        }
        return handleExceptionInternal(
                e, ProblemDetail.forStatusAndDetail(status, detail), headers, status, request);
    }

    private ResponseEntity<Object> invalidInput(
            Exception e, List<FieldProblem> problems, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, "Some fields are not valid");
        body.setProperty("errors", problems);
        return handleExceptionInternal(e, body, headers, status, request);
    }
}
