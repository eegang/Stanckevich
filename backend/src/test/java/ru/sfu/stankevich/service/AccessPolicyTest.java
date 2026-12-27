package ru.sfu.stankevich.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import ru.sfu.stankevich.domain.RepairRequest;
import ru.sfu.stankevich.domain.User;
import ru.sfu.stankevich.domain.enums.Role;
import ru.sfu.stankevich.error.ApiException;
import ru.sfu.stankevich.security.UserPrincipal;

class AccessPolicyTest {

    private final AccessPolicy policy = new AccessPolicy();

    @Test
    void deniesForeignClient() {
        UUID ownerId = UUID.randomUUID();
        UUID otherClientId = UUID.randomUUID();
        UserPrincipal foreignClient =
                new UserPrincipal(otherClientId, "c2@test.com", "Client 2", Role.CLIENT, true);
        RepairRequest request = buildRequest(ownerId, null);

        assertThatThrownBy(() -> policy.checkCanView(foreignClient, request))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                            assertThat(apiEx.getDetail()).isEqualTo("Access denied");
                        });
    }

    @Test
    void deniesUnassignedTechnician() {
        UserPrincipal tech =
                new UserPrincipal(UUID.randomUUID(), "t1@test.com", "Tech", Role.TECHNICIAN, true);
        RepairRequest request = buildRequest(UUID.randomUUID(), UUID.randomUUID());

        assertThatThrownBy(() -> policy.checkCanView(tech, request))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        RepairRequest unassigned = buildRequest(UUID.randomUUID(), null);
        assertThatThrownBy(() -> policy.checkCanView(tech, unassigned))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void failsClosedWhenUserOrRoleOrRequestIsNull() {
        RepairRequest request = buildRequest(UUID.randomUUID(), null);
        UserPrincipal nullRoleUser =
                new UserPrincipal(UUID.randomUUID(), "x@test.com", "NoRole", null, true);

        assertThatThrownBy(() -> policy.checkCanView(null, request))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> policy.checkCanView(nullRoleUser, request))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        UserPrincipal manager =
                new UserPrincipal(UUID.randomUUID(), "m@test.com", "Manager", Role.MANAGER, true);
        assertThatThrownBy(() -> policy.checkCanView(manager, null))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void checkCanViewOrNotFoundMasksForeignRequestsForClientAndTechnician() {
        UUID ownerId = UUID.randomUUID();
        RepairRequest request = buildRequest(ownerId, UUID.randomUUID());

        UserPrincipal foreignClient =
                new UserPrincipal(UUID.randomUUID(), "c2@test.com", "Client 2", Role.CLIENT, true);
        assertThatThrownBy(() -> policy.checkCanViewOrNotFound(foreignClient, request))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex -> {
                            ApiException apiEx = (ApiException) ex;
                            assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                            assertThat(apiEx.getDetail()).isEqualTo("Request not found");
                        });

        UserPrincipal foreignTech =
                new UserPrincipal(
                        UUID.randomUUID(), "t2@test.com", "Tech 2", Role.TECHNICIAN, true);
        assertThatThrownBy(() -> policy.checkCanViewOrNotFound(foreignTech, request))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.NOT_FOUND));

        UserPrincipal nullRole =
                new UserPrincipal(UUID.randomUUID(), "x@test.com", "Unknown", null, true);
        assertThatThrownBy(() -> policy.checkCanViewOrNotFound(nullRole, request))
                .isInstanceOf(ApiException.class)
                .satisfies(
                        ex ->
                                assertThat(((ApiException) ex).getStatus())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void allowsOwnerClientAssignedTechnicianAndManager() {
        UUID ownerId = UUID.randomUUID();
        UUID techId = UUID.randomUUID();
        RepairRequest request = buildRequest(ownerId, techId);

        policy.checkCanView(
                new UserPrincipal(ownerId, "c@test.com", "Client", Role.CLIENT, true), request);
        policy.checkCanView(
                new UserPrincipal(techId, "t@test.com", "Tech", Role.TECHNICIAN, true), request);
        policy.checkCanView(
                new UserPrincipal(UUID.randomUUID(), "m@test.com", "Manager", Role.MANAGER, true),
                request);
    }

    private RepairRequest buildRequest(UUID clientId, UUID techId) {
        User client = new User();
        client.setId(clientId);

        RepairRequest request = new RepairRequest();
        request.setId(UUID.randomUUID());
        request.setClient(client);

        if (techId != null) {
            User tech = new User();
            tech.setId(techId);
            request.setAssignedTo(tech);
        }
        return request;
    }
}
