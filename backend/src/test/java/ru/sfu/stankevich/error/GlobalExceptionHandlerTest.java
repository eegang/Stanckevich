package ru.sfu.stankevich.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;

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

        ResponseEntity<ErrorResponse> internal =
                handler.handleUnexpected(new RuntimeException("boom"));
        assertThat(internal.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(Objects.requireNonNull(internal.getBody()).detail())
                .isEqualTo("Internal server error");
    }
}
