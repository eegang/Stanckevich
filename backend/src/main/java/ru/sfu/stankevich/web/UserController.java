package ru.sfu.stankevich.web;

import jakarta.validation.Valid;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.UserRepository;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.web.dto.CreateUserPayload;
import ru.sfu.stankevich.web.dto.UpdateUserPayload;
import ru.sfu.stankevich.web.dto.UserDto;

@RestController
@RequestMapping("/users")
public class UserController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public UserController(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<UserDto> listUsers(@AuthenticationPrincipal UserPrincipal currentUser) {
        // P2: Clients cannot list users; technicians only see themselves; managers see all
        if (currentUser == null || currentUser.role() == null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
        }
        if (currentUser.role() == Role.MANAGER) {
            return userRepository.findAllByOrderByCreatedAtDesc().stream()
                    .map(UserDto::from)
                    .toList();
        }
        if (currentUser.role() == Role.TECHNICIAN) {
            return userRepository
                    .findById(currentUser.id())
                    .map(UserDto::from)
                    .map(List::of)
                    .orElse(List.of());
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
    }

    @GetMapping("/technicians")
    @Transactional(readOnly = true)
    public List<UserDto> listTechnicians(@AuthenticationPrincipal UserPrincipal currentUser) {
        if (currentUser == null
                || (currentUser.role() != Role.MANAGER && currentUser.role() != Role.TECHNICIAN)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
        }
        return userRepository.findAllByRoleAndActiveTrueOrderByFullNameAsc(Role.TECHNICIAN).stream()
                .map(UserDto::from)
                .toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public UserDto createUser(
            @Valid @RequestBody CreateUserPayload payload,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        requireManager(currentUser);

        String normalizedEmail = payload.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new ApiException(HttpStatus.CONFLICT, "Email already registered");
        }

        User user = new User();
        user.setEmail(normalizedEmail);
        user.setPasswordHash(passwordEncoder.encode(payload.password()));
        user.setFullName(payload.fullName().trim());
        user.setCompanyName(trimToNull(payload.companyName()));
        user.setPhone(trimToNull(payload.phone()));
        user.setRole(payload.role());
        user.setActive(true);

        User saved = userRepository.save(user);
        return UserDto.from(saved);
    }

    @PatchMapping("/{id}")
    @Transactional
    public UserDto updateUser(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateUserPayload payload,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        requireManager(currentUser);

        if (id.equals(currentUser.id())) {
            if (Boolean.FALSE.equals(payload.isActive())) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST, "Managers cannot disable their own account");
            }
            if (payload.role() != null && payload.role() != Role.MANAGER) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST, "Managers cannot change their own role");
            }
        }

        User user =
                userRepository
                        .findById(id)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));

        if (payload.fullName() != null) {
            String trimmedName = payload.fullName().trim();
            if (trimmedName.isEmpty()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Full name cannot be blank");
            }
            user.setFullName(trimmedName);
        }
        if (payload.companyName() != null) {
            user.setCompanyName(trimToNull(payload.companyName()));
        }
        if (payload.phone() != null) {
            user.setPhone(trimToNull(payload.phone()));
        }
        if (payload.role() != null) {
            user.setRole(payload.role());
        }
        if (payload.isActive() != null) {
            user.setActive(payload.isActive());
        }

        User saved = userRepository.save(user);
        return UserDto.from(saved);
    }

    private void requireManager(UserPrincipal currentUser) {
        if (currentUser == null || currentUser.role() != Role.MANAGER) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only managers can manage users");
        }
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
