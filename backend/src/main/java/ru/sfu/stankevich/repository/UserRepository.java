package ru.sfu.stankevich.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    List<User> findAllByRoleAndActiveTrue(Role role);

    List<User> findAllByRoleAndActiveTrueOrderByFullNameAsc(Role role);

    Optional<User> findByIdAndRoleAndActiveTrue(UUID id, Role role);

    List<User> findAllByOrderByCreatedAtDesc();
}
