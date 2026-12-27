package ru.sfu.stankevich.repository;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RepairRequest r WHERE r.id = :id")
    Optional<RepairRequest> findByIdForUpdate(@Param("id") UUID id);

    long countByAssignedToIdAndStatusIn(UUID assignedToId, Collection<RequestStatus> statuses);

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

    @Query(
            """
            SELECT COUNT(r.id)
            FROM RepairRequest r
            WHERE r.createdAt >= :from
              AND r.createdAt <= :to
            """)
    long countByPeriod(@Param("from") Instant from, @Param("to") Instant to);

    @Query(
            """
            SELECT r.status, COUNT(r.id)
            FROM RepairRequest r
            WHERE r.createdAt >= :from
              AND r.createdAt <= :to
            GROUP BY r.status
            """)
    List<Object[]> countByPeriodGroupedByStatus(
            @Param("from") Instant from, @Param("to") Instant to);

    @Query(
            """
            SELECT r.assignedTo.id, r.assignedTo.fullName, r.status, COUNT(r.id)
            FROM RepairRequest r
            WHERE r.createdAt >= :from
              AND r.createdAt <= :to
              AND r.assignedTo IS NOT NULL
            GROUP BY r.assignedTo.id, r.assignedTo.fullName, r.status
            ORDER BY r.assignedTo.fullName ASC
            """)
    List<Object[]> countByPeriodGroupedByTechnicianAndStatus(
            @Param("from") Instant from, @Param("to") Instant to);

    @EntityGraph(attributePaths = {"client", "machine", "assignedTo"})
    @Query(
            """
            SELECT r
            FROM RepairRequest r
            WHERE r.createdAt >= :from
              AND r.createdAt <= :to
              AND (:clientId IS NULL OR r.client.id = :clientId)
              AND (:assignedTo IS NULL OR r.assignedTo.id = :assignedTo)
            ORDER BY r.createdAt DESC
            """)
    List<RepairRequest> findAllByPeriod(
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("clientId") UUID clientId,
            @Param("assignedTo") UUID assignedTo,
            Pageable pageable);

    @Query(
            """
            SELECT r.assignedTo.id, r.status, COUNT(r.id)
            FROM RepairRequest r
            WHERE r.assignedTo IS NOT NULL
            GROUP BY r.assignedTo.id, r.status
            """)
    List<Object[]> countGroupedByTechnicianAndStatus();
}
