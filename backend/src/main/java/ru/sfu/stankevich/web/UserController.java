package ru.sfu.stankevich.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.UserAuditLog;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.RepairRequestRepository;
import ru.sfu.stankevich.repository.UserAuditLogRepository;
import ru.sfu.stankevich.repository.UserRepository;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.web.dto.CreateUserPayload;
import ru.sfu.stankevich.web.dto.ResetPasswordPayload;
import ru.sfu.stankevich.web.dto.TechnicianOptionDto;
import ru.sfu.stankevich.web.dto.UpdateUserPayload;
import ru.sfu.stankevich.web.dto.UserAuditLogDto;
import ru.sfu.stankevich.web.dto.UserDto;

@RestController
@RequestMapping("/users")
@Validated
public class UserController {

    private static final List<RequestStatus> ACTIVE_REQUEST_STATUSES =
            List.of(RequestStatus.IN_PROGRESS, RequestStatus.PAUSED);

    private final UserRepository userRepository;
    private final UserAuditLogRepository userAuditLogRepository;
    private final RepairRequestRepository repairRequestRepository;
    private final PasswordEncoder passwordEncoder;
    private final ObjectMapper objectMapper;

    public UserController(
            UserRepository userRepository,
            UserAuditLogRepository userAuditLogRepository,
            RepairRequestRepository repairRequestRepository,
            PasswordEncoder passwordEncoder,
            ObjectMapper objectMapper) {
        this.userRepository = userRepository;
        this.userAuditLogRepository = userAuditLogRepository;
        this.repairRequestRepository = repairRequestRepository;
        this.passwordEncoder = passwordEncoder;
        this.objectMapper = objectMapper;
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
    public List<TechnicianOptionDto> listTechnicians(
            @AuthenticationPrincipal UserPrincipal currentUser) {
        // S5: Restrict technician picker to MANAGER only and return minimal DTO without PII
        if (currentUser == null || currentUser.role() != Role.MANAGER) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
        }
        return userRepository.findAllByRoleAndActiveTrueOrderByFullNameAsc(Role.TECHNICIAN).stream()
                .map(TechnicianOptionDto::from)
                .toList();
    }

    @GetMapping("/audit")
    @Transactional(readOnly = true)
    public List<UserAuditLogDto> listAuditLogs(
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        requireManager(currentUser);
        return userAuditLogRepository
                .findAllByOrderByCreatedAtDesc(PageRequest.of(0, limit))
                .stream()
                .map(UserAuditLogDto::from)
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

        User saved = userRepository.saveAndFlush(user);

        Map<String, Object> createdSnapshot = new LinkedHashMap<>();
        createdSnapshot.put("email", saved.getEmail());
        createdSnapshot.put("full_name", saved.getFullName());
        createdSnapshot.put("role", saved.getRole().getValue());
        createdSnapshot.put("is_active", saved.isActive());
        createdSnapshot.put("company_name", saved.getCompanyName());
        createdSnapshot.put("phone", saved.getPhone());
        recordUserAudit(saved, currentUser.id(), "user_created", null, createdSnapshot);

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

        if (payload.version() != null && !Objects.equals(user.getVersion(), payload.version())) {
            throw new ApiException(HttpStatus.CONFLICT, "User was modified by another user");
        }

        boolean removesActiveManager =
                user.getRole() == Role.MANAGER
                        && user.isActive()
                        && ((payload.role() != null && payload.role() != Role.MANAGER)
                                || Boolean.FALSE.equals(payload.isActive()));
        if (removesActiveManager) {
            List<User> activeManagers = userRepository.findActiveByRoleForUpdate(Role.MANAGER);
            if (activeManagers.size() <= 1) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "Cannot demote or deactivate the last active manager");
            }
        }

        // M-2.2: Do not leave active requests stranded on a deactivated or demoted technician
        boolean removesActiveTechnician =
                user.getRole() == Role.TECHNICIAN
                        && user.isActive()
                        && ((payload.role() != null && payload.role() != Role.TECHNICIAN)
                                || Boolean.FALSE.equals(payload.isActive()));
        if (removesActiveTechnician
                && repairRequestRepository.countByAssignedToIdAndStatusIn(
                                id, ACTIVE_REQUEST_STATUSES)
                        > 0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Cannot deactivate or demote technician with active requests");
        }

        Map<String, Object> oldValues = new LinkedHashMap<>();
        Map<String, Object> newValues = new LinkedHashMap<>();
        boolean revokeSessions = false;

        if (payload.fullName() != null) {
            String trimmedName = payload.fullName().trim();
            if (trimmedName.isEmpty()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Full name cannot be blank");
            }
            if (!Objects.equals(user.getFullName(), trimmedName)) {
                oldValues.put("full_name", user.getFullName());
                newValues.put("full_name", trimmedName);
                user.setFullName(trimmedName);
            }
        }
        if (payload.companyName() != null) {
            String trimmedCompany = trimToNull(payload.companyName());
            if (!Objects.equals(user.getCompanyName(), trimmedCompany)) {
                oldValues.put("company_name", user.getCompanyName());
                newValues.put("company_name", trimmedCompany);
                user.setCompanyName(trimmedCompany);
            }
        }
        if (payload.phone() != null) {
            String trimmedPhone = trimToNull(payload.phone());
            if (!Objects.equals(user.getPhone(), trimmedPhone)) {
                oldValues.put("phone", user.getPhone());
                newValues.put("phone", trimmedPhone);
                user.setPhone(trimmedPhone);
            }
        }
        if (payload.role() != null && payload.role() != user.getRole()) {
            oldValues.put("role", user.getRole().getValue());
            newValues.put("role", payload.role().getValue());
            user.setRole(payload.role());
            revokeSessions = true;
        }
        if (payload.isActive() != null && payload.isActive() != user.isActive()) {
            oldValues.put("is_active", user.isActive());
            newValues.put("is_active", payload.isActive());
            user.setActive(payload.isActive());
            if (!payload.isActive()) {
                revokeSessions = true;
            }
        }

        if (revokeSessions) {
            user.incrementTokenVersion();
        }

        User saved = userRepository.saveAndFlush(user);
        if (!newValues.isEmpty()) {
            recordUserAudit(saved, currentUser.id(), "user_updated", oldValues, newValues);
        }
        return UserDto.from(saved);
    }

    @PostMapping("/{id}/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void resetPassword(
            @PathVariable UUID id,
            @Valid @RequestBody ResetPasswordPayload payload,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        requireManager(currentUser);

        if (id.equals(currentUser.id())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Managers must use change-password for their own account");
        }

        User user =
                userRepository
                        .findById(id)
                        .orElseThrow(
                                () -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));

        user.setPasswordHash(passwordEncoder.encode(payload.newPassword()));
        user.incrementTokenVersion();
        User saved = userRepository.saveAndFlush(user);

        recordUserAudit(
                saved, currentUser.id(), "password_reset", null, Map.of("sessions_revoked", true));
    }

    private void recordUserAudit(
            User targetUser,
            UUID actorId,
            String action,
            Map<String, ?> oldValue,
            Map<String, ?> newValue) {
        UserAuditLog logEntry = new UserAuditLog();
        logEntry.setTargetUser(targetUser);
        logEntry.setPerformedBy(userRepository.getReferenceById(actorId));
        logEntry.setAction(action);
        logEntry.setOldValue(toJson(oldValue));
        logEntry.setNewValue(toJson(newValue));
        userAuditLogRepository.save(logEntry);
    }

    private String toJson(Map<String, ?> map) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(map);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize user audit log payload", ex);
        }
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
