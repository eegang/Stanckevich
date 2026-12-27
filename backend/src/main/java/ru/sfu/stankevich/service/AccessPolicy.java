package ru.sfu.stankevich.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.security.UserPrincipal;

/**
 * Политика разграничения доступа (RBAC) к заявкам на ремонт (fail-closed).
 *
 * <p>Доступ разрешён только явно: менеджеру — ко всем заявкам, клиенту — только к собственным,
 * технику — только к назначенным на него. Любые иные роли и случаи отклоняются.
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
        if (user == null || user.role() == null || request == null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
        }
        if (user.role() == Role.MANAGER) {
            return;
        }
        if (user.role() == Role.CLIENT
                && request.getClient() != null
                && request.getClient().getId().equals(user.id())) {
            return;
        }
        if (user.role() == Role.TECHNICIAN
                && request.getAssignedTo() != null
                && request.getAssignedTo().getId().equals(user.id())) {
            return;
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "Access denied");
    }

    /**
     * Проверяет доступ к заявке и скрывает факт существования чужих UUID для {@code CLIENT} и
     * {@code TECHNICIAN}, возвращая {@code 404 NOT_FOUND} вместо {@code 403 FORBIDDEN}.
     *
     * @param user текущий аутентифицированный пользователь
     * @param request заявка на ремонт
     */
    public void checkCanViewOrNotFound(UserPrincipal user, RepairRequest request) {
        try {
            checkCanView(user, request);
        } catch (ApiException ex) {
            if (user != null && (user.role() == Role.CLIENT || user.role() == Role.TECHNICIAN)) {
                throw new ApiException(HttpStatus.NOT_FOUND, "Request not found");
            }
            throw ex;
        }
    }
}
