package ru.sfu.stankevich.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.sfu.stankevich.domain.Comment;

public interface CommentRepository extends JpaRepository<Comment, UUID> {

    @EntityGraph(attributePaths = {"author"})
    List<Comment> findAllByRequestIdOrderByCreatedAtAsc(UUID requestId);

    @EntityGraph(attributePaths = {"author"})
    List<Comment> findAllByRequestIdAndInternalFalseOrderByCreatedAtAsc(UUID requestId);
}
