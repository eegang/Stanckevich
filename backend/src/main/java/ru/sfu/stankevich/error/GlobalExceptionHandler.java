package ru.sfu.stankevich.error;

import jakarta.persistence.OptimisticLockException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ErrorResponse> handleApiException(ApiException ex) {
        String slug = ex.getStatus().name().toLowerCase(Locale.ROOT).replace('_', '-');
        return problem(ex.getStatus(), slug, ex.getDetail());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        String message =
                ex.getBindingResult().getFieldErrors().stream()
                        .map(FieldError::getDefaultMessage)
                        .filter(msg -> msg != null && !msg.isBlank())
                        .collect(Collectors.joining("; "));
        if (message.isBlank()) {
            message = "Validation error";
        }
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "validation-error", message);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> handleConstraintViolation(
            ConstraintViolationException ex) {
        String message =
                ex.getConstraintViolations().stream()
                        .map(ConstraintViolation::getMessage)
                        .filter(msg -> msg != null && !msg.isBlank())
                        .collect(Collectors.joining("; "));
        if (message.isBlank()) {
            message = "Validation error";
        }
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "validation-error", message);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ErrorResponse> handleMethodValidation(
            HandlerMethodValidationException ex) {
        String message =
                ex.getParameterValidationResults().stream()
                        .flatMap(result -> result.getResolvableErrors().stream())
                        .map(MessageSourceResolvable::getDefaultMessage)
                        .filter(msg -> msg != null && !msg.isBlank())
                        .collect(Collectors.joining("; "));
        if (message.isBlank()) {
            message = "Validation error";
        }
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "validation-error", message);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        return problem(
                HttpStatus.PAYLOAD_TOO_LARGE,
                "payload-too-large",
                "File size exceeds maximum limit of 10MB");
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(NoResourceFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "not-found", "Resource not found");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotAllowed(
            HttpRequestMethodNotSupportedException ex) {
        ResponseEntity.BodyBuilder builder =
                ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        Set<HttpMethod> supported = ex.getSupportedHttpMethods();
        if (supported != null && !supported.isEmpty()) {
            builder.header(
                    HttpHeaders.ALLOW,
                    supported.stream().map(HttpMethod::name).collect(Collectors.joining(", ")));
        }
        return builder.body(
                ErrorResponse.of(
                        HttpStatus.METHOD_NOT_ALLOWED,
                        "method-not-allowed",
                        "HTTP method '" + ex.getMethod() + "' is not supported"));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleUnsupportedMediaType(
            HttpMediaTypeNotSupportedException ex) {
        return problem(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "unsupported-media-type",
                "Unsupported media type");
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ErrorResponse> handleMissingPart(MissingServletRequestPartException ex) {
        return problem(
                HttpStatus.BAD_REQUEST,
                "bad-request",
                "Missing required multipart part '" + ex.getRequestPartName() + "'");
    }

    @ExceptionHandler({
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class,
        MissingServletRequestParameterException.class,
        IllegalArgumentException.class
    })
    public ResponseEntity<ErrorResponse> handleBadRequest(Exception ex) {
        String detail;
        if (ex instanceof HttpMessageNotReadableException) {
            detail = "Malformed request body";
        } else if (ex instanceof MethodArgumentTypeMismatchException mismatch) {
            detail = "Invalid value for parameter '" + mismatch.getName() + "'";
        } else if (ex instanceof MissingServletRequestParameterException missing) {
            detail = "Missing required parameter '" + missing.getParameterName() + "'";
        } else {
            detail = "Invalid request parameter";
        }
        LOG.debug("Bad request: {}", ex.getMessage());
        return problem(HttpStatus.BAD_REQUEST, "bad-request", detail);
    }

    @ExceptionHandler(ErrorResponseException.class)
    public ResponseEntity<ErrorResponse> handleErrorResponseException(ErrorResponseException ex) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.BAD_REQUEST;
        }
        String slug = status.name().toLowerCase(Locale.ROOT).replace('_', '-');
        String detail = ex.getBody().getDetail();
        if (detail == null || detail.isBlank()) {
            detail = status.getReasonPhrase();
        }
        return problem(status, slug, detail);
    }

    @ExceptionHandler({
        ObjectOptimisticLockingFailureException.class,
        OptimisticLockException.class
    })
    public ResponseEntity<ErrorResponse> handleOptimisticLock(Exception ex) {
        LOG.warn("Optimistic locking conflict: {}", ex.getMessage());
        return problem(
                HttpStatus.CONFLICT,
                "conflict",
                "Resource was modified concurrently. Please refresh and try again.");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleConflict(DataIntegrityViolationException ex) {
        LOG.warn("Data integrity conflict: {}", ex.getMessage());
        return problem(HttpStatus.CONFLICT, "conflict", "Data integrity conflict");
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        return problem(HttpStatus.FORBIDDEN, "forbidden", "Access denied");
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ErrorResponse> handleAuthentication(AuthenticationException ex) {
        return problem(HttpStatus.UNAUTHORIZED, "unauthorized", "Invalid token");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
        LOG.error("Unhandled exception", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Internal server error");
    }

    private ResponseEntity<ErrorResponse> problem(HttpStatus status, String slug, String detail) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(ErrorResponse.of(status, slug, detail));
    }
}
