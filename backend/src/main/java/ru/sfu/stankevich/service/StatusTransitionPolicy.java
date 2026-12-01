package ru.sfu.stankevich.service;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.error.ApiException;

/**
 * Политика переходов жизненного цикла заявки на ремонт (машина состояний).
 *
 * <p>Допустимые переходы: {@code NEW -> IN_PROGRESS}, {@code IN_PROGRESS -> PAUSED | DONE}, {@code
 * PAUSED -> IN_PROGRESS}. Переход в {@code PAUSED} требует обязательного комментария.
 */
@Component
public class StatusTransitionPolicy {

    private static final Map<RequestStatus, Set<RequestStatus>> ALLOWED_TRANSITIONS =
            new EnumMap<>(RequestStatus.class);

    static {
        ALLOWED_TRANSITIONS.put(RequestStatus.NEW, Set.of(RequestStatus.IN_PROGRESS));
        ALLOWED_TRANSITIONS.put(
                RequestStatus.IN_PROGRESS, Set.of(RequestStatus.PAUSED, RequestStatus.DONE));
        ALLOWED_TRANSITIONS.put(RequestStatus.PAUSED, Set.of(RequestStatus.IN_PROGRESS));
        ALLOWED_TRANSITIONS.put(RequestStatus.DONE, Set.of());
    }

    /**
     * Проверяет допустимость перехода между статусами заявки.
     *
     * @param currentStatus текущий статус заявки
     * @param nextStatus целевой статус заявки
     * @param comment комментарий к переходу (обязателен при переходе в {@code PAUSED})
     * @throws ApiException с кодом {@code 400 BAD_REQUEST}, если переход запрещён или отсутствует
     *     комментарий паузы
     */
    public void validate(RequestStatus currentStatus, RequestStatus nextStatus, String comment) {
        if (currentStatus == null || nextStatus == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid status transition");
        }
        Set<RequestStatus> allowed = ALLOWED_TRANSITIONS.getOrDefault(currentStatus, Set.of());
        if (!allowed.contains(nextStatus)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid status transition");
        }
        if (nextStatus == RequestStatus.PAUSED && (comment == null || comment.isBlank())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Pause comment is required");
        }
    }
}
