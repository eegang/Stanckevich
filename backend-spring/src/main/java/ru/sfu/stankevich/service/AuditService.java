package ru.sfu.stankevich.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import ru.sfu.stankevich.domain.AuditLog;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.repository.AuditLogRepository;

import java.util.Map;

@Service
public class AuditService {

    private final AuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;

    public AuditService(AuditLogRepository auditLogRepository, ObjectMapper objectMapper) {
        this.auditLogRepository = auditLogRepository;
        this.objectMapper = objectMapper;
    }

    public AuditLog log(
            RepairRequest request,
            User performedBy,
            String action,
            String oldStatus,
            String newStatus,
            Map<String, ?> oldValue,
            Map<String, ?> newValue,
            String comment
    ) {
        AuditLog entry = new AuditLog();
        entry.setRequest(request);
        entry.setPerformedBy(performedBy);
        entry.setAction(action);
        entry.setOldStatus(oldStatus);
        entry.setNewStatus(newStatus);
        entry.setOldValue(toJson(oldValue));
        entry.setNewValue(toJson(newValue));
        entry.setComment(comment);
        return auditLogRepository.save(entry);
    }

    private String toJson(Map<String, ?> map) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(map);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize audit log payload", ex);
        }
    }
}
