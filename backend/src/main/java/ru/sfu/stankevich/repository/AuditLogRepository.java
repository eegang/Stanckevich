package ru.sfu.stankevich.repository;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.sfu.stankevich.domain.AuditLog;

import java.util.List;
import java.util.UUID;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

    @EntityGraph(attributePaths = {"performedBy"})
    List<AuditLog> findAllByRequestIdOrderByCreatedAtDesc(UUID requestId);
}
