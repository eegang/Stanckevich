package ru.sfu.stankevich.repository;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.sfu.stankevich.domain.Machine;

public interface MachineRepository extends JpaRepository<Machine, UUID> {

    Optional<Machine> findByOwnerIdAndSerialNumber(UUID ownerId, String serialNumber);

    Optional<Machine>
            findFirstByOwnerIdAndSerialNumberIsNullAndMachineNameIgnoreCaseAndMachineTypeIgnoreCase(
                    UUID ownerId, String machineName, String machineType);
}
