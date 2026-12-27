package ru.sfu.stankevich.service;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.UserRepository;
import ru.sfu.stankevich.security.JwtService;
import ru.sfu.stankevich.web.dto.ChangePasswordRequest;
import ru.sfu.stankevich.web.dto.LoginRequest;
import ru.sfu.stankevich.web.dto.RegisterRequest;
import ru.sfu.stankevich.web.dto.UserDto;

@Service
public class AuthService {

    /**
     * Valid BCrypt (cost 12) hash used when an email does not exist so login timing matches a real
     * password verification and resists timing-based email enumeration.
     */
    static final String DUMMY_BCRYPT_HASH =
            "$2a$12$Cov70q0ywlOIpWJ2pCH76uE85cwjQZ/KBeayJmX/s3Xr5YUZRQO9W";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public record AuthSession(UserDto user, String token, int tokenVersion) {}

    public AuthService(
            UserRepository userRepository, PasswordEncoder passwordEncoder, JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public AuthSession register(RegisterRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new ApiException(HttpStatus.CONFLICT, "Email already registered");
        }

        User user = new User();
        user.setEmail(normalizedEmail);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setFullName(request.fullName().trim());
        user.setCompanyName(trimToNull(request.companyName()));
        user.setPhone(trimToNull(request.phone()));
        // P1: Always force CLIENT role on public self-registration
        user.setRole(Role.CLIENT);
        user.setActive(true);

        User saved = userRepository.save(user);
        String token = jwtService.generateToken(saved.getId(), saved.getTokenVersion());
        return new AuthSession(UserDto.from(saved), token, saved.getTokenVersion());
    }

    @Transactional(readOnly = true)
    public AuthSession login(LoginRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        Optional<User> userOpt = userRepository.findByEmail(normalizedEmail);
        if (userOpt.isEmpty()) {
            passwordEncoder.matches(request.password(), DUMMY_BCRYPT_HASH);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }

        User user = userOpt.get();
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }

        // L2: Unified 401 response for disabled accounts so attackers cannot confirm valid
        // credentials for deactivated accounts.
        if (!user.isActive()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }

        String token = jwtService.generateToken(user.getId(), user.getTokenVersion());
        return new AuthSession(UserDto.from(user), token, user.getTokenVersion());
    }

    @Transactional
    public AuthSession changePassword(UUID userId, ChangePasswordRequest request) {
        User user =
                userRepository
                        .findById(userId)
                        .orElseThrow(
                                () ->
                                        new ApiException(
                                                HttpStatus.UNAUTHORIZED,
                                                "User not found or inactive"));
        if (!user.isActive()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "User not found or inactive");
        }
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Current password is incorrect");
        }
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.incrementTokenVersion();
        User saved = userRepository.saveAndFlush(user);
        String token = jwtService.generateToken(saved.getId(), saved.getTokenVersion());
        return new AuthSession(UserDto.from(saved), token, saved.getTokenVersion());
    }

    @Transactional
    public void logout(UUID userId) {
        userRepository
                .findById(userId)
                .ifPresent(
                        user -> {
                            user.incrementTokenVersion();
                            userRepository.save(user);
                        });
    }

    @Transactional(readOnly = true)
    public UserDto getMe(UUID userId) {
        User user =
                userRepository
                        .findById(userId)
                        .orElseThrow(
                                () ->
                                        new ApiException(
                                                HttpStatus.UNAUTHORIZED,
                                                "User not found or inactive"));
        if (!user.isActive()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "User not found or inactive");
        }
        return UserDto.from(user);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
