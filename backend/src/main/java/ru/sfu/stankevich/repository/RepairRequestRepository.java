package ru.sfu.stankevich.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.enums.RequestStatus;

public interface RepairRequestRepository
        extends JpaRepository<RepairRequest, UUID>, JpaSpecificationExecutor<RepairRequest> {

    @Override
    @EntityGraph(attributePaths = {"client", "machine", "assignedTo"})
    Page<RepairRequest> findAll(Specification<RepairRequest> spec, Pageable pageable);

    @EntityGraph(attributePaths = {"client", "machine", "assignedTo"})
    Optional<RepairRequest> findWithRelationsById(UUID id);

    @Query(
            """
            SELECT r.status, COUNT(r.id)
            FROM RepairRequest r
            WHERE (:clientId IS NULL OR r.client.id = :clientId)
              AND (:assignedTo IS NULL OR r.assignedTo.id = :assignedTo)
            GROUP BY r.status
            """)
    List<Object[]> countGroupedByStatus(
            @Param("clientId") UUID clientId, @Param("assignedTo") UUID assignedTo);

    interface StatusCountProjection {
        RequestStatus getStatus();

        long getTotal();
    }
}
