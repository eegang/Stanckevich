package ru.sfu.stankevich.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.sfu.stankevich.security.AuthCookieService;
import ru.sfu.stankevich.security.JwtService;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.service.AuthService;
import ru.sfu.stankevich.web.dto.AuthResponse;
import ru.sfu.stankevich.web.dto.ChangePasswordRequest;
import ru.sfu.stankevich.web.dto.LoginRequest;
import ru.sfu.stankevich.web.dto.RegisterRequest;
import ru.sfu.stankevich.web.dto.UserDto;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final AuthCookieService authCookieService;
    private final JwtService jwtService;

    public AuthController(
            AuthService authService, AuthCookieService authCookieService, JwtService jwtService) {
        this.authService = authService;
        this.authCookieService = authCookieService;
        this.jwtService = jwtService;
    }

    @PostMapping("/register")
    public AuthResponse register(
            @Valid @RequestBody RegisterRequest request, HttpServletResponse response) {
        AuthService.AuthSession session = authService.register(request);
        authCookieService.addAuthCookies(
                response, session.user().id(), session.tokenVersion(), session.token());
        return new AuthResponse(session.user());
    }

    @PostMapping("/login")
    public AuthResponse login(
            @Valid @RequestBody LoginRequest request, HttpServletResponse response) {
        AuthService.AuthSession session = authService.login(request);
        authCookieService.addAuthCookies(
                response, session.user().id(), session.tokenVersion(), session.token());
        return new AuthResponse(session.user());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(
            @AuthenticationPrincipal UserPrincipal principal, HttpServletResponse response) {
        if (principal != null) {
            authService.logout(principal.id());
        }
        authCookieService.clearAuthCookies(response);
    }

    @PostMapping("/change-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(
            @Valid @RequestBody ChangePasswordRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletResponse response) {
        AuthService.AuthSession session = authService.changePassword(principal.id(), request);
        authCookieService.addAuthCookies(
                response, session.user().id(), session.tokenVersion(), session.token());
    }

    @GetMapping("/me")
    public UserDto me(
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest request,
            HttpServletResponse response) {
        UserDto user = authService.getMe(principal.id());
        String sessionToken =
                AuthCookieService.readCookie(request, authCookieService.getSessionCookieName());
        Optional<JwtService.TokenClaims> claims =
                sessionToken != null ? jwtService.extractClaims(sessionToken) : Optional.empty();
        int tokenVersion = claims.map(JwtService.TokenClaims::tokenVersion).orElse(0);
        authCookieService.ensureSignedXsrfCookie(request, response, principal.id(), tokenVersion);
        return user;
    }
}
