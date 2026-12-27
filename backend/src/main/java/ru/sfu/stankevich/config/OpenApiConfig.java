package ru.sfu.stankevich.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.sfu.stankevich.security.AuthCookieService;

@Configuration
public class OpenApiConfig {

    static final String COOKIE_AUTH_SCHEME = "cookieAuth";
    static final String CSRF_TOKEN_SCHEME = "csrfToken";

    @Bean
    public OpenAPI stankevichOpenApi() {
        return new OpenAPI()
                .info(
                        new Info()
                                .title("Stankevich API")
                                .description(
                                        "REST API информационной системы учёта и ремонта "
                                                + "станочного оборудования «Stankevich»")
                                .version("1.1.0"))
                .addSecurityItem(
                        new SecurityRequirement()
                                .addList(COOKIE_AUTH_SCHEME)
                                .addList(CSRF_TOKEN_SCHEME))
                .components(
                        new Components()
                                .addSecuritySchemes(
                                        COOKIE_AUTH_SCHEME,
                                        new SecurityScheme()
                                                .name(AuthCookieService.DEFAULT_SESSION_COOKIE_NAME)
                                                .type(SecurityScheme.Type.APIKEY)
                                                .in(SecurityScheme.In.COOKIE)
                                                .description(
                                                        "HttpOnly; SameSite=Strict cookie с"
                                                                + " JWT-сессией (в HTTPS/prod при"
                                                                + " JWT_COOKIE_SECURE=true"
                                                                + " используется префикс __Host-:"
                                                                + " __Host-stankevich_session;"
                                                                + " заголовок Authorization не"
                                                                + " поддерживается)"))
                                .addSecuritySchemes(
                                        CSRF_TOKEN_SCHEME,
                                        new SecurityScheme()
                                                .name(AuthCookieService.XSRF_HEADER_NAME)
                                                .type(SecurityScheme.Type.APIKEY)
                                                .in(SecurityScheme.In.HEADER)
                                                .description(
                                                        "Double-submit CSRF-токен, совпадающий со"
                                                                + " значением cookie XSRF-TOKEN (в"
                                                                + " HTTPS/prod при"
                                                                + " JWT_COOKIE_SECURE=true:"
                                                                + " __Host-XSRF-TOKEN; обязателен"
                                                                + " для POST/PUT/PATCH/DELETE)")));
    }
}
