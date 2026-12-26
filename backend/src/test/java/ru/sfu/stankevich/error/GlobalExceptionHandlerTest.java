package ru.sfu.stankevich.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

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

        ResponseEntity<ErrorResponse> internal =
                handler.handleUnexpected(new RuntimeException("boom"));
        assertThat(internal.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(Objects.requireNonNull(internal.getBody()).detail())
                .isEqualTo("Internal server error");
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
