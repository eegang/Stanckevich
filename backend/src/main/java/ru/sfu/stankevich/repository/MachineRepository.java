package ru.sfu.stankevich.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.sfu.stankevich.domain.Machine;

import java.util.Optional;
import java.util.UUID;

public interface MachineRepository extends JpaRepository<Machine, UUID> {

    Optional<Machine> findByOwnerIdAndSerialNumber(UUID ownerId, String serialNumber);
}
