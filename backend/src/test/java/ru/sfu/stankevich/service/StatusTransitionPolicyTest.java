package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import ru.sfu.stankevich.domain.enums.RequestStatus;
import ru.sfu.stankevich.error.ApiException;

class StatusTransitionPolicyTest {

    private final StatusTransitionPolicy policy = new StatusTransitionPolicy();

    @Test
    void allowsValidTransitions() {
        policy.validate(RequestStatus.NEW, RequestStatus.IN_PROGRESS, null);
        policy.validate(RequestStatus.IN_PROGRESS, RequestStatus.PAUSED, "Waiting for spare part");
        policy.validate(RequestStatus.IN_PROGRESS, RequestStatus.DONE, null);
        policy.validate(RequestStatus.PAUSED, RequestStatus.IN_PROGRESS, null);
    }

    @Test
    void rejectsInvalidTransition() {
        assertThatThrownBy(() -> policy.validate(RequestStatus.NEW, RequestStatus.DONE, null))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail()).isEqualTo("Invalid status transition");
                        });
    }

    @Test
    void requiresCommentWhenPausing() {
        assertThatThrownBy(
                        () ->
                                policy.validate(
                                        RequestStatus.IN_PROGRESS, RequestStatus.PAUSED, "   "))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(apiEx.getDetail()).isEqualTo("Pause comment is required");
                        });
    }

    @Test
    void rejectsTransitionsFromDone() {
        assertThatThrownBy(
                        () -> policy.validate(RequestStatus.DONE, RequestStatus.IN_PROGRESS, null))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
