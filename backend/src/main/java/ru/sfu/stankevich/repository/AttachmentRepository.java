package ru.sfu.stankevich.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.sfu.stankevich.domain.Attachment;

public interface AttachmentRepository extends JpaRepository<Attachment, UUID> {

    List<Attachment> findAllByRequestIdOrderByCreatedAtAsc(UUID requestId);
}
