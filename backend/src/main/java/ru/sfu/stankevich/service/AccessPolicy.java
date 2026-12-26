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
}
