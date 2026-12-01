package ru.sfu.stankevich.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.security.UserPrincipal;

/**
 * Политика разграничения доступа (RBAC) к заявкам на ремонт.
 *
 * <p>Клиент имеет доступ только к собственным заявкам, техник — только к назначенным на него,
 * менеджер — ко всем заявкам предприятия.
 */
@Component
public class AccessPolicy {

    /**
     * Проверяет право пользователя на просмотр и работу с заявкой.
     *
     * @param user текущий аутентифицированный пользователь
     * @param request заявка на ремонт
     * @throws ApiException с кодом {@code 403 FORBIDDEN}, если доступ запрещён
     */
    public void checkCanView(UserPrincipal user, RepairRequest request) {
        if (user.role() == Role.CLIENT) {
            if (!request.getClient().getId().equals(user.id())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
            }
        } else if (user.role() == Role.TECHNICIAN) {
            if (request.getAssignedTo() == null
                    || !request.getAssignedTo().getId().equals(user.id())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
            }
        }
    }
}
