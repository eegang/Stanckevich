package ru.sfu.stankevich.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.security.UserPrincipal;

@Component
public class AccessPolicy {

    public void checkCanView(UserPrincipal user, RepairRequest request) {
        if (user.role() == Role.CLIENT) {
            if (!request.getClient().getId().equals(user.id())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
            }
        } else if (user.role() == Role.TECHNICIAN) {
            if (request.getAssignedTo() == null || !request.getAssignedTo().getId().equals(user.id())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
            }
        }
    }
}
