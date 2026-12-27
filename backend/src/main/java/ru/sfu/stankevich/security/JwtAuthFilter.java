package ru.sfu.stankevich.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.sfu.stankevich.config.AppProperties;
import ru.sfu.stankevich.repository.UserRepository;

/**
 * Аутентификация строго по {@code HttpOnly}-cookie {@code stankevich_session} (заголовок {@code
 * Authorization: Bearer} не принимается) с проверкой {@code isActive} и {@code tokenVersion}.
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final String sessionCookieName;

    public JwtAuthFilter(
            JwtService jwtService, UserRepository userRepository, AppProperties properties) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        String configured = properties.getJwt().getCookieName();
        this.sessionCookieName =
                configured != null && !configured.isBlank()
                        ? configured.trim()
                        : AuthCookieService.DEFAULT_SESSION_COOKIE_NAME;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = AuthCookieService.readCookie(request, sessionCookieName);
            if (token != null && !token.isBlank()) {
                Optional<JwtService.TokenClaims> claimsOpt = jwtService.extractClaims(token.trim());
                claimsOpt.ifPresent(
                        claims ->
                                userRepository
                                        .findById(claims.userId())
                                        .filter(
                                                user ->
                                                        user.isActive()
                                                                && user.getTokenVersion()
                                                                        == claims.tokenVersion())
                                        .map(UserPrincipal::from)
                                        .ifPresent(
                                                principal -> {
                                                    UsernamePasswordAuthenticationToken auth =
                                                            new UsernamePasswordAuthenticationToken(
                                                                    principal,
                                                                    null,
                                                                    principal.getAuthorities());
                                                    auth.setDetails(
                                                            new WebAuthenticationDetailsSource()
                                                                    .buildDetails(request));
                                                    SecurityContextHolder.getContext()
                                                            .setAuthentication(auth);
                                                }));
            }
        }
        filterChain.doFilter(request, response);
    }
}
