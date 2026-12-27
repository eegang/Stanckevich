package ru.sfu.stankevich.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void returnsRfc9457ProblemDetailsForApiAndSecurityExceptions() {
        ResponseEntity<ErrorResponse> notFound =
                handler.handleApiException(
                        new ApiException(HttpStatus.NOT_FOUND, "Request not found"));
        assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFound.getHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        ErrorResponse body404 = Objects.requireNonNull(notFound.getBody());
        assertThat(body404.type()).isEqualTo("https://stankevich.sfu.ru/problems/not-found");
        assertThat(body404.title()).isEqualTo("Not Found");
        assertThat(body404.status()).isEqualTo(404);
        assertThat(body404.detail()).isEqualTo("Request not found");

        ResponseEntity<ErrorResponse> unauth =
                handler.handleAuthentication(new BadCredentialsException("bad"));
        assertThat(unauth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(Objects.requireNonNull(unauth.getBody()).status()).isEqualTo(401);

        ResponseEntity<ErrorResponse> forbidden =
                handler.handleAccessDenied(new AccessDeniedException("denied"));
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(Objects.requireNonNull(forbidden.getBody()).status()).isEqualTo(403);

        ResponseEntity<ErrorResponse> conflict =
                handler.handleConflict(new DataIntegrityViolationException("dup"));
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(Objects.requireNonNull(conflict.getBody()).status()).isEqualTo(409);

        ResponseEntity<ErrorResponse> optLock =
                handler.handleOptimisticLock(
                        new ObjectOptimisticLockingFailureException("RepairRequest", "id-1"));
        assertThat(optLock.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(Objects.requireNonNull(optLock.getBody()).status()).isEqualTo(409);
        assertThat(optLock.getBody().detail()).doesNotContain("RepairRequest");

        ResponseEntity<ErrorResponse> payloadTooLarge =
                handler.handleMaxUploadSize(new MaxUploadSizeExceededException(10_485_760L));
        assertThat(payloadTooLarge.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);

        ResponseEntity<ErrorResponse> internal =
                handler.handleUnexpected(new RuntimeException("boom"));
        assertThat(internal.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(Objects.requireNonNull(internal.getBody()).detail())
                .isEqualTo("Internal server error");
    }

    @Test
    void handlesSpringMvc4xxExceptionsWithoutReturning500() {
        ResponseEntity<ErrorResponse> noResource =
                handler.handleNotFound(new NoResourceFoundException(HttpMethod.GET, "/missing"));
        assertThat(noResource.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(Objects.requireNonNull(noResource.getBody()).detail())
                .isEqualTo("Resource not found");

        HttpRequestMethodNotSupportedException methodEx =
                new HttpRequestMethodNotSupportedException("DELETE", List.of("GET", "POST"));
        ResponseEntity<ErrorResponse> methodNotAllowed = handler.handleMethodNotAllowed(methodEx);
        assertThat(methodNotAllowed.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(methodNotAllowed.getHeaders().getFirst(HttpHeaders.ALLOW))
                .isEqualTo("GET, POST");
        assertThat(Objects.requireNonNull(methodNotAllowed.getBody()).detail()).contains("DELETE");

        ResponseEntity<ErrorResponse> unsupportedMedia =
                handler.handleUnsupportedMediaType(
                        new HttpMediaTypeNotSupportedException(MediaType.TEXT_PLAIN, List.of()));
        assertThat(unsupportedMedia.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);

        ResponseEntity<ErrorResponse> missingPart =
                handler.handleMissingPart(new MissingServletRequestPartException("file"));
        assertThat(missingPart.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(Objects.requireNonNull(missingPart.getBody()).detail()).contains("file");

        ResponseEntity<ErrorResponse> errorResponseEx =
                handler.handleErrorResponseException(new ErrorResponseException(HttpStatus.GONE));
        assertThat(errorResponseEx.getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(Objects.requireNonNull(errorResponseEx.getBody()).status()).isEqualTo(410);
    }

    @Test
    @SuppressWarnings("unchecked")
    void extractsValidationMessagesForBeanConstraintAndMethodValidation() {
        BeanPropertyBindingResult binding = new BeanPropertyBindingResult(new Object(), "payload");
        binding.addError(new FieldError("payload", "email", "Email is required"));
        MethodArgumentNotValidException manv = mock(MethodArgumentNotValidException.class);
        when(manv.getBindingResult()).thenReturn(binding);
        ResponseEntity<ErrorResponse> validationResp = handler.handleValidation(manv);
        assertThat(validationResp.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(Objects.requireNonNull(validationResp.getBody()).detail())
                .isEqualTo("Email is required");

        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        when(violation.getMessage()).thenReturn("must be less than or equal to 200");
        ResponseEntity<ErrorResponse> constraintResp =
                handler.handleConstraintViolation(
                        new ConstraintViolationException(Set.of(violation)));
        assertThat(constraintResp.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(Objects.requireNonNull(constraintResp.getBody()).detail())
                .isEqualTo("must be less than or equal to 200");

        HandlerMethodValidationException methodValEx = mock(HandlerMethodValidationException.class);
        ParameterValidationResult paramResult = mock(ParameterValidationResult.class);
        when(paramResult.getResolvableErrors())
                .thenReturn(
                        List.of(
                                new DefaultMessageSourceResolvable(
                                        new String[] {"Size"},
                                        "Idempotency-Key must be at most 128 characters")));
        when(methodValEx.getParameterValidationResults()).thenReturn(List.of(paramResult));
        ResponseEntity<ErrorResponse> methodValResp = handler.handleMethodValidation(methodValEx);
        assertThat(methodValResp.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(Objects.requireNonNull(methodValResp.getBody()).detail())
                .isEqualTo("Idempotency-Key must be at most 128 characters");
    }

    @Test
    void sanitizesBadRequestDetailsWithoutLeakingJavaTypes() {
        HttpInputMessage dummyMsg =
                new HttpInputMessage() {
                    @Override
                    public java.io.InputStream getBody() {
                        return new ByteArrayInputStream("{bad".getBytes(StandardCharsets.UTF_8));
                    }

                    @Override
                    public HttpHeaders getHeaders() {
                        return new HttpHeaders();
                    }
                };
        ResponseEntity<ErrorResponse> unreadable =
                handler.handleBadRequest(
                        new HttpMessageNotReadableException(
                                "Cannot deserialize value of type `java.util.UUID`", dummyMsg));
        assertThat(unreadable.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(Objects.requireNonNull(unreadable.getBody()).detail())
                .isEqualTo("Malformed request body")
                .doesNotContain("java.util.UUID");

        ResponseEntity<ErrorResponse> typeMismatch =
                handler.handleBadRequest(
                        new MethodArgumentTypeMismatchException(
                                "abc",
                                java.util.UUID.class,
                                "id",
                                null,
                                new IllegalArgumentException("bad uuid")));
        assertThat(typeMismatch.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(Objects.requireNonNull(typeMismatch.getBody()).detail())
                .isEqualTo("Invalid value for parameter 'id'")
                .doesNotContain("java.util.UUID");

        ResponseEntity<ErrorResponse> missingParam =
                handler.handleBadRequest(
                        new MissingServletRequestParameterException("page", "int"));
        assertThat(missingParam.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(Objects.requireNonNull(missingParam.getBody()).detail())
                .isEqualTo("Missing required parameter 'page'");

        ResponseEntity<ErrorResponse> illegalArg =
                handler.handleBadRequest(
                        new IllegalArgumentException("ru.sfu.stankevich.InternalDetail"));
        assertThat(illegalArg.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(Objects.requireNonNull(illegalArg.getBody()).detail())
                .isEqualTo("Invalid request parameter")
                .doesNotContain("ru.sfu");
    }
}
