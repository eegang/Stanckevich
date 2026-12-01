package ru.sfu.stankevich.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.sfu.stankevich.domain.AuditLog;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

    @EntityGraph(attributePaths = {"performedBy"})
    List<AuditLog> findAllByRequestIdOrderByCreatedAtDesc(UUID requestId);
}
