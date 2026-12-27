package ru.sfu.stankevich.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.junit.jupiter.api.Test;
import ru.sfu.stankevich.security.AuthCookieService;

class OpenApiConfigTest {

    @Test
    void definesCookieAuthAndCsrfTokenSchemesWithoutBearerAuth() {
        OpenAPI openApi = new OpenApiConfig().stankevichOpenApi();

        assertThat(openApi.getInfo().getVersion()).isEqualTo("1.1.0");
        assertThat(openApi.getComponents()).isNotNull();
        assertThat(openApi.getComponents().getSecuritySchemes())
                .containsKeys(OpenApiConfig.COOKIE_AUTH_SCHEME, OpenApiConfig.CSRF_TOKEN_SCHEME)
                .doesNotContainKey("bearerAuth");

        SecurityScheme cookieAuth =
                openApi.getComponents().getSecuritySchemes().get(OpenApiConfig.COOKIE_AUTH_SCHEME);
        assertThat(cookieAuth.getType()).isEqualTo(SecurityScheme.Type.APIKEY);
        assertThat(cookieAuth.getIn()).isEqualTo(SecurityScheme.In.COOKIE);
        assertThat(cookieAuth.getName()).isEqualTo(AuthCookieService.DEFAULT_SESSION_COOKIE_NAME);
        assertThat(cookieAuth.getDescription()).contains("__Host-stankevich_session");

        SecurityScheme csrfToken =
                openApi.getComponents().getSecuritySchemes().get(OpenApiConfig.CSRF_TOKEN_SCHEME);
        assertThat(csrfToken.getType()).isEqualTo(SecurityScheme.Type.APIKEY);
        assertThat(csrfToken.getIn()).isEqualTo(SecurityScheme.In.HEADER);
        assertThat(csrfToken.getName()).isEqualTo(AuthCookieService.XSRF_HEADER_NAME);
        assertThat(csrfToken.getDescription()).contains("__Host-XSRF-TOKEN");

        assertThat(openApi.getSecurity())
                .hasSize(1)
                .first()
                .satisfies(
                        req ->
                                assertThat(req)
                                        .containsKeys(
                                                OpenApiConfig.COOKIE_AUTH_SCHEME,
                                                OpenApiConfig.CSRF_TOKEN_SCHEME)
                                        .doesNotContainKey("bearerAuth"));
    }
}
