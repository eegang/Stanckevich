package ru.sfu.stankevich.repository;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    List<User> findAllByRoleAndActiveTrue(Role role);

    List<User> findAllByRoleAndActiveTrueOrderByFullNameAsc(Role role);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.role = :role AND u.active = true ORDER BY u.id ASC")
    List<User> findActiveByRoleForUpdate(@Param("role") Role role);

    Optional<User> findByIdAndRoleAndActiveTrue(UUID id, Role role);

    List<User> findAllByOrderByCreatedAtDesc();
}
