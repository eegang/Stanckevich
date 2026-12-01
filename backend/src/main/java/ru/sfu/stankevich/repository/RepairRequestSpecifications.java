package ru.sfu.stankevich.repository;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.data.jpa.domain.Specification;
import ru.sfu.stankevich.domain.Machine;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.security.UserPrincipal;

public final class RepairRequestSpecifications {

    private RepairRequestSpecifications() {}

    public static Specification<RepairRequest> withFilters(
            UserPrincipal currentUser,
            RequestStatus status,
            String search,
            UUID clientId,
            UUID assignedTo) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (currentUser.role() == Role.CLIENT) {
                predicates.add(cb.equal(root.get("client").get("id"), currentUser.id()));
            } else if (currentUser.role() == Role.TECHNICIAN) {
                predicates.add(cb.equal(root.get("assignedTo").get("id"), currentUser.id()));
            } else {
                if (clientId != null) {
                    predicates.add(cb.equal(root.get("client").get("id"), clientId));
                }
                if (assignedTo != null) {
                    predicates.add(cb.equal(root.get("assignedTo").get("id"), assignedTo));
                }
            }

            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }

            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
                Join<RepairRequest, Machine> machineJoin = root.join("machine", JoinType.INNER);
                predicates.add(
                        cb.or(
                                cb.like(cb.lower(machineJoin.get("machineName")), pattern),
                                cb.like(cb.lower(root.get("description")), pattern),
                                cb.like(
                                        cb.lower(cb.coalesce(machineJoin.get("serialNumber"), "")),
                                        pattern)));
            }

            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
