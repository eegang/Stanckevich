package ru.sfu.stankevich.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.sfu.stankevich.domain.SystemAuditLog;

public interface SystemAuditLogRepository extends JpaRepository<SystemAuditLog, UUID> {

    List<SystemAuditLog> findAllByEntityTypeAndEntityIdOrderByCreatedAtDesc(
            String entityType, UUID entityId);
}
