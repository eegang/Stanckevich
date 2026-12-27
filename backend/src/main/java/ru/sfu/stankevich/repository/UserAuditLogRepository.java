package ru.sfu.stankevich.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.sfu.stankevich.domain.UserAuditLog;

public interface UserAuditLogRepository extends JpaRepository<UserAuditLog, UUID> {

    @EntityGraph(attributePaths = {"targetUser", "performedBy"})
    List<UserAuditLog> findAllByTargetUserIdOrderByCreatedAtDesc(UUID targetUserId);

    @EntityGraph(attributePaths = {"targetUser", "performedBy"})
    List<UserAuditLog> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
