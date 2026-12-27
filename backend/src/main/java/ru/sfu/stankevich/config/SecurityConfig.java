package ru.sfu.stankevich.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import ru.sfu.stankevich.error.ErrorResponse;
import ru.sfu.stankevich.security.AuthRateLimitFilter;
import ru.sfu.stankevich.security.CsrfCookieFilter;
import ru.sfu.stankevich.security.JwtAuthFilter;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final AuthRateLimitFilter authRateLimitFilter;
    private final CsrfCookieFilter csrfCookieFilter;
    private final JwtAuthFilter jwtAuthFilter;
    private final ObjectMapper objectMapper;
    private final boolean springdocEnabled;

    public SecurityConfig(
            AuthRateLimitFilter authRateLimitFilter,
            CsrfCookieFilter csrfCookieFilter,
            JwtAuthFilter jwtAuthFilter,
            ObjectMapper objectMapper,
            @Value("${springdoc.api-docs.enabled:false}") boolean springdocEnabled) {
        this.authRateLimitFilter = authRateLimitFilter;
        this.csrfCookieFilter = csrfCookieFilter;
        this.jwtAuthFilter = jwtAuthFilter;
        this.objectMapper = objectMapper;
        this.springdocEnabled = springdocEnabled;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    // M-2.5: Prevent Spring Boot from registering security filters twice in the global servlet
    // filter chain (they are explicitly ordered inside SecurityFilterChain below).
    @Bean
    public FilterRegistrationBean<JwtAuthFilter> jwtAuthFilterRegistration(JwtAuthFilter filter) {
        FilterRegistrationBean<JwtAuthFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<CsrfCookieFilter> csrfCookieFilterRegistration(
            CsrfCookieFilter filter) {
        FilterRegistrationBean<CsrfCookieFilter> registration =
                new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<AuthRateLimitFilter> authRateLimitFilterRegistration(
            AuthRateLimitFilter filter) {
        FilterRegistrationBean<AuthRateLimitFilter> registration =
                new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http.csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(
                        auth -> {
                            auth.requestMatchers(
                                            "/auth/login",
                                            "/auth/register",
                                            "/auth/logout",
                                            "/health")
                                    .permitAll();
                            if (springdocEnabled) {
                                auth.requestMatchers(
                                                "/swagger-ui/**",
                                                "/swagger-ui.html",
                                                "/v3/api-docs/**")
                                        .permitAll();
                            }
                            auth.anyRequest().authenticated();
                        })
                .exceptionHandling(
                        ex ->
                                ex.authenticationEntryPoint(
                                                (req, res, authEx) ->
                                                        writeError(
                                                                res,
                                                                HttpServletResponse.SC_UNAUTHORIZED,
                                                                "Invalid token"))
                                        .accessDeniedHandler(
                                                (req, res, accessEx) ->
                                                        writeError(
                                                                res,
                                                                HttpServletResponse.SC_FORBIDDEN,
                                                                "Access denied")))
                // C-2: Reject invalid Origin/CSRF before reading bodies or consuming rate limits.
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(csrfCookieFilter, JwtAuthFilter.class)
                .addFilterAfter(authRateLimitFilter, CsrfCookieFilter.class)
                .build();
    }

    private void writeError(HttpServletResponse response, int status, String detail)
            throws IOException {
        HttpStatus httpStatus = HttpStatus.valueOf(status);
        String slug = status == HttpServletResponse.SC_UNAUTHORIZED ? "unauthorized" : "forbidden";
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), ErrorResponse.of(httpStatus, slug, detail));
    }
}
