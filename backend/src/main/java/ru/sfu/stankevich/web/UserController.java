package ru.sfu.stankevich.web;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.repository.UserRepository;
import ru.sfu.stankevich.security.UserPrincipal;
import ru.sfu.stankevich.web.dto.UserDto;

@RestController
@RequestMapping("/users")
public class UserController {

    private final UserRepository userRepository;

    public UserController(UserRepository userRepository) {
        this.userRepository = userRepository;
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
}
