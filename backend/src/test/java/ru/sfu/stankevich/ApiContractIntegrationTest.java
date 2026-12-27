package ru.sfu.stankevich;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import ru.sfu.stankevich.repository.SystemAuditLogRepository;

class ApiContractIntegrationTest extends AbstractIntegrationTest {

    private static final String DEMO_PASSWORD = "Stankevich2026!";
    private static final String SESSION_COOKIE = "stankevich_session";
    private static final String XSRF_COOKIE = "XSRF-TOKEN";
    private static final String XSRF_HEADER = "X-XSRF-TOKEN";

    private static final byte[] VALID_PNG_BYTES = createValidPng();
    private static final byte[] VALID_PDF_BYTES =
            "%PDF-1.7\n1 0 obj << /Type /Catalog >> endobj\n%%EOF\n"
                    .getBytes(StandardCharsets.UTF_8);

    @Autowired private MockMvc mockMvc;

    @Autowired private ObjectMapper objectMapper;

    @Autowired private SystemAuditLogRepository systemAuditLogRepository;

    @Test
    void healthOpenApiAndMvcErrorCodesWorkCorrectly() throws Exception {
        mockMvc.perform(get("/api/health").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.database").value("connected"));

        mockMvc.perform(get("/api/v3/api-docs").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists())
                .andExpect(jsonPath("$.paths").exists())
                .andExpect(jsonPath("$.info.version").value("1.1.0"));

        AuthSession manager = loginAndGetSession("manager@test.com", DEMO_PASSWORD);

        // H1: Non-existent route -> 404 (not 500)
        mockMvc.perform(withSession(get("/api/nonexistent-endpoint").contextPath("/api"), manager))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        // H1 & P3: Unsupported HTTP method -> 405 with Allow header
        mockMvc.perform(withCsrf(delete("/api/health").contextPath("/api"), manager))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(status().is(405))
                .andExpect(header().exists(HttpHeaders.ALLOW))
                .andExpect(jsonPath("$.status").value(405));

        // H1: Unsupported media type -> 415 (not 500)
        mockMvc.perform(
                        post("/api/auth/login")
                                .contextPath("/api")
                                .contentType(MediaType.TEXT_PLAIN)
                                .content("not-json"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.status").value(415));
    }

    @Test
    void cookieOnlyAuthCsrfRevocationPasswordLifecycleAndUserAudit() throws Exception {
        // Unauthenticated -> 401
        mockMvc.perform(get("/api/auth/me").contextPath("/api"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").isNotEmpty());

        // H-6: Unauthenticated logout still returns 204 and clears cookies
        mockMvc.perform(post("/api/auth/logout").contextPath("/api"))
                .andExpect(status().isNoContent());

        // Wrong password -> 401
        mockMvc.perform(
                        post("/api/auth/login")
                                .contextPath("/api")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {"email":"manager@test.com","password":"wrong-password"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid credentials"));

        // S1: Cookie-only login returns user without token field, sets HttpOnly cookie + signed
        // XSRF
        AuthSession manager = loginAndGetSession("manager@test.com", DEMO_PASSWORD);
        AuthSession tech = loginAndGetSession("tech1@test.com", DEMO_PASSWORD);
        AuthSession client = loginAndGetSession("client@test.com", DEMO_PASSWORD);

        // S1: Authorization: Bearer header is NOT accepted (strictly cookie-only)
        mockMvc.perform(
                        get("/api/auth/me")
                                .contextPath("/api")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + manager.sessionCookie().getValue()))
                .andExpect(status().isUnauthorized());

        // /auth/me returns snake_case fields via session cookie
        mockMvc.perform(withSession(get("/api/auth/me").contextPath("/api"), client))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("client@test.com"))
                .andExpect(jsonPath("$.full_name").value("Петров Алексей"))
                .andExpect(jsonPath("$.role").value("client"))
                .andExpect(jsonPath("$.is_active").value(true));

        // H-7: Weak password rejected on registration (422)
        mockMvc.perform(
                        post("/api/auth/register")
                                .contextPath("/api")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {
                                  "email": "weak@test.com",
                                  "password": "password123",
                                  "full_name": "Weak User"
                                }
                                """))
                .andExpect(status().isUnprocessableEntity());

        // P1/S1/H-7: Registering with role=manager yields role=client, sets cookies, NO token in
        // JSON
        MvcResult regRes =
                mockMvc.perform(
                                post("/api/auth/register")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                {
                                  "email": "attacker@test.com",
                                  "password": "StrongPass2026!",
                                  "full_name": "Test User",
                                  "company_name": "Test Co",
                                  "role": "manager"
                                }
                                """))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.user.role").value("client"))
                        .andExpect(jsonPath("$.token").doesNotExist())
                        .andReturn();

        AuthSession regSession = extractSession(regRes);

        // H-7: Change own password rotates session + signed CSRF cookie and revokes old cookie
        MvcResult changePwdRes =
                mockMvc.perform(
                                withCsrf(
                                        post("/api/auth/change-password")
                                                .contextPath("/api")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        """
                                {
                                  "current_password": "StrongPass2026!",
                                  "new_password": "NewStrongPass2026!"
                                }
                                """),
                                        regSession))
                        .andExpect(status().isNoContent())
                        .andReturn();
        AuthSession rotatedSession = extractSessionWithoutJson(changePwdRes);

        // Old cookie is immediately revoked (401)
        mockMvc.perform(withSession(get("/api/auth/me").contextPath("/api"), regSession))
                .andExpect(status().isUnauthorized());

        // S1: Logout without CSRF header rejected -> 403
        mockMvc.perform(withSession(post("/api/auth/logout").contextPath("/api"), rotatedSession))
                .andExpect(status().isForbidden());

        // S1: Logout with CSRF succeeds (204) and immediately revokes the cookie (401 on reuse!)
        mockMvc.perform(withCsrf(post("/api/auth/logout").contextPath("/api"), rotatedSession))
                .andExpect(status().isNoContent());

        mockMvc.perform(withSession(get("/api/auth/me").contextPath("/api"), rotatedSession))
                .andExpect(status().isUnauthorized());

        // Duplicate email registration must return 409 Conflict
        mockMvc.perform(
                        post("/api/auth/register")
                                .contextPath("/api")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {
                                  "email": "attacker@test.com",
                                  "password": "StrongPass2026!",
                                  "full_name": "Test User"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Email already registered"));

        // P2: /users returns 403 for client, 1 item for tech, all users for manager
        mockMvc.perform(withSession(get("/api/users").contextPath("/api"), client))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Access denied"));

        mockMvc.perform(withSession(get("/api/users").contextPath("/api"), tech))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].email").value("tech1@test.com"));

        mockMvc.perform(withSession(get("/api/users").contextPath("/api"), manager))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.length()")
                                .value(org.hamcrest.Matchers.greaterThanOrEqualTo(4)));

        // S5: /users/technicians blocked for CLIENT and TECHNICIAN (403); MANAGER gets minimal DTO
        mockMvc.perform(withSession(get("/api/users/technicians").contextPath("/api"), client))
                .andExpect(status().isForbidden());

        mockMvc.perform(withSession(get("/api/users/technicians").contextPath("/api"), tech))
                .andExpect(status().isForbidden());

        mockMvc.perform(withSession(get("/api/users/technicians").contextPath("/api"), manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").isNotEmpty())
                .andExpect(jsonPath("$[0].full_name").isNotEmpty())
                .andExpect(jsonPath("$[0].email").doesNotExist())
                .andExpect(jsonPath("$[0].phone").doesNotExist());

        // H3 & S11 & H-7 & P3: Manager creates user, resets password, checks audit, deactivates
        mockMvc.perform(
                        withCsrf(
                                post("/api/users")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                {
                                  "email": "blocked@test.com",
                                  "password": "StrongPass2026!",
                                  "full_name": "Client Attempt",
                                  "role": "technician"
                                }
                                """),
                                client))
                .andExpect(status().isForbidden());

        MvcResult createdUserRes =
                mockMvc.perform(
                                withCsrf(
                                        post("/api/users")
                                                .contextPath("/api")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        """
                                {
                                  "email": "newtech@test.com",
                                  "password": "StrongPass2026!",
                                  "full_name": "Новый Техник",
                                  "role": "technician",
                                  "phone": "+7-900-000-00-00"
                                }
                                """),
                                        manager))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.role").value("technician"))
                        .andExpect(jsonPath("$.is_active").value(true))
                        .andExpect(jsonPath("$.version").value(0))
                        .andReturn();

        String createdUserId =
                objectMapper
                        .readTree(createdUserRes.getResponse().getContentAsString())
                        .get("id")
                        .asText();

        AuthSession newTechSession = loginAndGetSession("newtech@test.com", "StrongPass2026!");

        // H-7: Manager resets password -> old cookie revoked immediately
        mockMvc.perform(
                        withCsrf(
                                post("/api/users/" + createdUserId + "/reset-password")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"new_password\":\"ResetStrong2026!\"}"),
                                manager))
                .andExpect(status().isNoContent());

        mockMvc.perform(withSession(get("/api/auth/me").contextPath("/api"), newTechSession))
                .andExpect(status().isUnauthorized());

        AuthSession resetTechSession = loginAndGetSession("newtech@test.com", "ResetStrong2026!");

        // Deactivate and demote user (no active requests on newtech)
        mockMvc.perform(
                        withCsrf(
                                patch("/api/users/" + createdUserId)
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"is_active\":false,\"role\":\"client\",\"version\":1}"),
                                manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.is_active").value(false))
                .andExpect(jsonPath("$.role").value("client"))
                .andExpect(jsonPath("$.version").value(2));

        // S1: Existing cookie immediately revoked after deactivation/role change
        mockMvc.perform(withSession(get("/api/auth/me").contextPath("/api"), resetTechSession))
                .andExpect(status().isUnauthorized());

        // P3: GET /users/audit allowed for manager (sees password_reset/user_created/user_updated)
        mockMvc.perform(withSession(get("/api/users/audit").contextPath("/api"), client))
                .andExpect(status().isForbidden());

        mockMvc.perform(withSession(get("/api/users/audit").contextPath("/api"), manager))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.length()")
                                .value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));

        // L2: Disabled account login returns unified 401 Invalid credentials (not 403)
        mockMvc.perform(
                        post("/api/auth/login")
                                .contextPath("/api")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {"email":"newtech@test.com","password":"ResetStrong2026!"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid credentials"));

        // Manager cannot disable or demote self or reset own password via admin endpoint
        mockMvc.perform(
                        withCsrf(
                                patch("/api/users/22222222-2222-2222-2222-222222222222")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"is_active\":false}"),
                                manager))
                .andExpect(status().isBadRequest());

        mockMvc.perform(
                        withCsrf(
                                post("/api/users/22222222-2222-2222-2222-222222222222/reset-password")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"new_password\":\"ResetStrong2026!\"}"),
                                manager))
                .andExpect(status().isBadRequest())
                .andExpect(
                        jsonPath("$.detail")
                                .value("Managers must use change-password for their own account"));
    }

    @Test
    void fullRequestLifecycleAndRound4SecurityAuditHardeningChecks() throws Exception {
        AuthSession client = loginAndGetSession("client@test.com", DEMO_PASSWORD);
        AuthSession manager = loginAndGetSession("manager@test.com", DEMO_PASSWORD);
        AuthSession tech1 = loginAndGetSession("tech1@test.com", DEMO_PASSWORD);
        AuthSession tech2 = loginAndGetSession("tech2@test.com", DEMO_PASSWORD);

        String tech1Id = "33333333-3333-3333-3333-333333333333";

        // 1. H4: Only CLIENT can create requests; MANAGER and TECHNICIAN get 403
        String createBody =
                """
                {
                  "machine_name": "Токарный станок 16К20",
                  "machine_type": "Токарный станок",
                  "serial_number": "SN-16K20-001",
                  "description": "Посторонний шум в коробке скоростей",
                  "contact_person": "Петров Алексей"
                }
                """;
        mockMvc.perform(
                        withCsrf(
                                post("/api/requests")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(createBody),
                                manager))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                        withCsrf(
                                post("/api/requests")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(createBody),
                                tech1))
                .andExpect(status().isForbidden());

        // Client creates request with serial_number and Idempotency-Key
        MvcResult createRes =
                mockMvc.perform(
                                withCsrf(
                                        post("/api/requests")
                                                .contextPath("/api")
                                                .header("Idempotency-Key", "it-key-001")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(createBody),
                                        client))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.status").value("new"))
                        .andExpect(jsonPath("$.version").value(0))
                        .andExpect(jsonPath("$.machine_name").value("Токарный станок 16К20"))
                        .andExpect(jsonPath("$.client_name").value("Петров Алексей"))
                        .andExpect(jsonPath("$.serial_number").value("SN-16K20-001"))
                        .andReturn();

        String requestId =
                objectMapper
                        .readTree(createRes.getResponse().getContentAsString())
                        .get("id")
                        .asText();

        // Idempotent replay with same key & same payload returns same request ID
        mockMvc.perform(
                        withCsrf(
                                post("/api/requests")
                                        .contextPath("/api")
                                        .header("Idempotency-Key", "it-key-001")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(createBody),
                                client))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(requestId));

        // Reusing Idempotency-Key with different payload -> 409 Conflict
        mockMvc.perform(
                        withCsrf(
                                post("/api/requests")
                                        .contextPath("/api")
                                        .header("Idempotency-Key", "it-key-001")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                {
                                  "machine_name": "Другой станок",
                                  "machine_type": "Фрезерный",
                                  "description": "Другое описание",
                                  "contact_person": "Петров Алексей"
                                }
                                """),
                                client))
                .andExpect(status().isConflict());

        // H-4: Existing serial_number with DIFFERENT name/type -> 409 Conflict
        mockMvc.perform(
                        withCsrf(
                                post("/api/requests")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                {
                                  "machine_name": "Совсем другой станок",
                                  "machine_type": "Фрезерный",
                                  "serial_number": "SN-16K20-001",
                                  "description": "Ошибка серийника",
                                  "contact_person": "Петров Алексей"
                                }
                                """),
                                client))
                .andExpect(status().isConflict());

        // Reuse same serial_number with matching name/type succeeds
        mockMvc.perform(
                        withCsrf(
                                post("/api/requests")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                {
                                  "machine_name": "Токарный станок 16К20",
                                  "machine_type": "Токарный станок",
                                  "serial_number": "SN-16K20-001",
                                  "description": "Повторная диагностика",
                                  "contact_person": "Петров Алексей"
                                }
                                """),
                                client))
                .andExpect(status().isCreated());

        // Optional serial_number (null)
        MvcResult deletableRes =
                mockMvc.perform(
                                withCsrf(
                                        post("/api/requests")
                                                .contextPath("/api")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        """
                                {
                                  "machine_name": "Пресс гидравлический",
                                  "machine_type": "Пресс",
                                  "description": "Падение давления масла",
                                  "contact_person": "Петров Алексей"
                                }
                                """),
                                        client))
                        .andExpect(status().isCreated())
                        .andExpect(
                                jsonPath("$.serial_number")
                                        .value(org.hamcrest.Matchers.nullValue()))
                        .andReturn();
        String deletableRequestId =
                objectMapper
                        .readTree(deletableRes.getResponse().getContentAsString())
                        .get("id")
                        .asText();

        // M-2.3: Cannot transition unassigned NEW -> IN_PROGRESS without assigning a technician
        mockMvc.perform(
                        withCsrf(
                                post("/api/requests/" + requestId + "/status")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"status\":\"in_progress\",\"version\":0}"),
                                manager))
                .andExpect(status().isBadRequest());

        // Manager unread-count returns bare number >= 3 and /notifications respects SQL limit (M3)
        MvcResult unreadRes =
                mockMvc.perform(
                                withSession(
                                        get("/api/notifications/unread-count").contextPath("/api"),
                                        manager))
                        .andExpect(status().isOk())
                        .andReturn();
        long unreadCount = Long.parseLong(unreadRes.getResponse().getContentAsString().trim());
        assertThat(unreadCount).isGreaterThanOrEqualTo(3);

        mockMvc.perform(
                        withSession(
                                get("/api/notifications").contextPath("/api").param("limit", "1"),
                                manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        // 2. S5 & H-3: /requests/report restricted to MANAGER; returns truncated + returned_count
        mockMvc.perform(withSession(get("/api/requests/report").contextPath("/api"), client))
                .andExpect(status().isForbidden());

        mockMvc.perform(withSession(get("/api/requests/report").contextPath("/api"), tech1))
                .andExpect(status().isForbidden());

        mockMvc.perform(withSession(get("/api/requests/report").contextPath("/api"), manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)))
                .andExpect(jsonPath("$.truncated").value(false))
                .andExpect(
                        jsonPath("$.returned_count")
                                .value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));

        // List, search (including machine_type & unassigned filter), workload, stats, and P5
        mockMvc.perform(
                        withSession(
                                get("/api/requests")
                                        .contextPath("/api")
                                        .param("page", "1")
                                        .param("limit", "10")
                                        .param("status", "new")
                                        .param("search", "16K20")
                                        .param("unassigned", "true")
                                        .param("sort", "machine_name")
                                        .param("order", "asc"),
                                manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.meta.page").value(1))
                .andExpect(jsonPath("$.meta.limit").value(10))
                .andExpect(jsonPath("$.meta.total").value(2));

        // Search by machine_type (FR-04) and escaped '%' wildcard
        mockMvc.perform(
                        withSession(
                                get("/api/requests").contextPath("/api").param("search", "Пресс"),
                                manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.total").value(1));

        mockMvc.perform(
                        withSession(
                                get("/api/requests").contextPath("/api").param("search", "%"),
                                manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.total").value(0));

        // Workload endpoint for manager; 403 for client
        mockMvc.perform(withSession(get("/api/requests/workload").contextPath("/api"), manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        mockMvc.perform(withSession(get("/api/requests/workload").contextPath("/api"), client))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                        withSession(
                                get("/api/requests")
                                        .contextPath("/api")
                                        .param("sort", "password_hash"),
                                manager))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid sort field"));

        mockMvc.perform(withSession(get("/api/requests/stats").contextPath("/api"), client))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.new").value(3))
                .andExpect(jsonPath("$.in_progress").value(0))
                .andExpect(jsonPath("$.paused").value(0))
                .andExpect(jsonPath("$.done").value(0));

        // 3. S10: Missing version on assign -> 422
        mockMvc.perform(
                        withCsrf(
                                post("/api/requests/" + requestId + "/assign")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"technician_id\":\"" + tech1Id + "\"}"),
                                manager))
                .andExpect(status().isUnprocessableEntity());

        // Manager assigns tech1 with version=0 -> status becomes in_progress, version=1
        MvcResult assignRes =
                mockMvc.perform(
                                withCsrf(
                                        post("/api/requests/" + requestId + "/assign")
                                                .contextPath("/api")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        "{\"technician_id\":\""
                                                                + tech1Id
                                                                + "\",\"version\":0}"),
                                        manager))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("in_progress"))
                        .andExpect(jsonPath("$.assigned_to").value(tech1Id))
                        .andExpect(jsonPath("$.assigned_technician_name").value("Иванов Игорь"))
                        .andReturn();
        long currentVersion =
                objectMapper
                        .readTree(assignRes.getResponse().getContentAsString())
                        .get("version")
                        .asLong();

        // M-2.2: Cannot deactivate technician who has active (in_progress) requests
        mockMvc.perform(
                        withCsrf(
                                patch("/api/users/" + tech1Id)
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"is_active\":false}"),
                                manager))
                .andExpect(status().isBadRequest())
                .andExpect(
                        jsonPath("$.detail")
                                .value(
                                        "Cannot deactivate or demote technician with active"
                                                + " requests"));

        // M1: Stale version on PATCH returns 409 Conflict
        mockMvc.perform(
                        withCsrf(
                                patch("/api/requests/" + requestId)
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"internal_notes\":\"stale\",\"version\":0}"),
                                manager))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Request was modified by another user"));

        // L2 & M-1: Unassigned tech2 gets 404 on request, attachments, comments, and download
        mockMvc.perform(withSession(get("/api/requests/" + requestId).contextPath("/api"), tech2))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Request not found"));

        mockMvc.perform(
                        withSession(
                                get("/api/requests/" + requestId + "/attachments")
                                        .contextPath("/api"),
                                tech2))
                .andExpect(status().isNotFound());

        mockMvc.perform(
                        withSession(
                                get("/api/requests/" + requestId + "/comments").contextPath("/api"),
                                tech2))
                .andExpect(status().isNotFound());

        // P3: PATCH cannot bypass state machine
        mockMvc.perform(
                        withCsrf(
                                patch("/api/requests/" + requestId)
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"status\":\"new\",\"version\":"
                                                        + currentVersion
                                                        + "}"),
                                manager))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid status transition"));

        MvcResult patchNotesRes =
                mockMvc.perform(
                                withCsrf(
                                        patch("/api/requests/" + requestId)
                                                .contextPath("/api")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        "{\"internal_notes\":\"Проверить"
                                                                + " подшипник\",\"version\":"
                                                                + currentVersion
                                                                + "}"),
                                        manager))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.internal_notes").value("Проверить подшипник"))
                        .andReturn();
        currentVersion =
                objectMapper
                        .readTree(patchNotesRes.getResponse().getContentAsString())
                        .get("version")
                        .asLong();

        // P1.1: Client must NOT see internal_notes or audit_logs
        mockMvc.perform(withSession(get("/api/requests/" + requestId).contextPath("/api"), client))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.internal_notes").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.audit_logs.length()").value(0));

        mockMvc.perform(
                        withSession(
                                get("/api/requests/" + requestId + "/audit").contextPath("/api"),
                                client))
                .andExpect(status().isForbidden());

        // 4. Comments: internal comment hidden from client
        mockMvc.perform(
                        withCsrf(
                                post("/api/requests/" + requestId + "/comments")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                {"request_id":"%s","body":"Внутренняя заметка","is_internal":true}
                                """
                                                        .formatted(requestId)),
                                tech1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.is_internal").value(true));

        mockMvc.perform(
                        withCsrf(
                                post("/api/requests/" + requestId + "/comments")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                {"request_id":"%s","body":"Приступили к диагностике","is_internal":false}
                                """
                                                        .formatted(requestId)),
                                tech1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.is_internal").value(false));

        mockMvc.perform(
                        withSession(
                                get("/api/requests/" + requestId + "/comments").contextPath("/api"),
                                client))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].body").value("Приступили к диагностике"));

        // 5. H1 missing part -> 400; H-2 polyglot PDF rejected; valid PDF & re-encoded PNG accepted
        mockMvc.perform(
                        withCsrf(
                                multipart("/api/requests/" + requestId + "/upload")
                                        .contextPath("/api"),
                                client))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        MockMultipartFile activePdf =
                new MockMultipartFile(
                        "file",
                        "evil.pdf",
                        "application/pdf",
                        "%PDF-1.7\n/JavaScript (alert(1))\n%%EOF\n"
                                .getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(
                        withCsrf(
                                multipart("/api/requests/" + requestId + "/upload")
                                        .file(activePdf)
                                        .contextPath("/api"),
                                client))
                .andExpect(status().isBadRequest());

        MockMultipartFile cleanPdf =
                new MockMultipartFile("file", "act.html", "application/pdf", VALID_PDF_BYTES);
        mockMvc.perform(
                        withCsrf(
                                multipart("/api/requests/" + requestId + "/upload")
                                        .file(cleanPdf)
                                        .contextPath("/api"),
                                client))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.file_name").value("act.pdf"));

        MockMultipartFile pngFile =
                new MockMultipartFile("file", "photo.png", "image/png", VALID_PNG_BYTES);
        MvcResult uploadRes =
                mockMvc.perform(
                                withCsrf(
                                        multipart("/api/requests/" + requestId + "/upload")
                                                .file(pngFile)
                                                .contextPath("/api"),
                                        client))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.file_name").value("photo.png"))
                        .andExpect(
                                jsonPath("$.url")
                                        .value(
                                                org.hamcrest.Matchers.startsWith(
                                                        "/requests/"
                                                                + requestId
                                                                + "/attachments/")))
                        .andReturn();

        String uploadedUrl =
                objectMapper
                        .readTree(uploadRes.getResponse().getContentAsString())
                        .get("url")
                        .asText();

        // Unauthenticated download -> 401
        mockMvc.perform(get("/api" + uploadedUrl).contextPath("/api"))
                .andExpect(status().isUnauthorized());

        // M-1: Foreign technician download -> 404 (not 403)
        mockMvc.perform(withSession(get("/api" + uploadedUrl).contextPath("/api"), tech2))
                .andExpect(status().isNotFound());

        // Authorized client download -> 200 with security headers
        mockMvc.perform(withSession(get("/api" + uploadedUrl).contextPath("/api"), client))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        // 6. Status transitions with required version + S10 DONE immutability
        mockMvc.perform(
                        withCsrf(
                                post("/api/requests/" + requestId + "/status")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"status\":\"paused\",\"version\":"
                                                        + currentVersion
                                                        + "}"),
                                tech1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Pause comment is required"));

        MvcResult pausedRes =
                mockMvc.perform(
                                withCsrf(
                                        post("/api/requests/" + requestId + "/status")
                                                .contextPath("/api")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        "{\"status\":\"paused\",\"comment\":\"Ожидаем"
                                                                + " подшипник\",\"version\":"
                                                                + currentVersion
                                                                + "}"),
                                        tech1))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("paused"))
                        .andReturn();
        currentVersion =
                objectMapper
                        .readTree(pausedRes.getResponse().getContentAsString())
                        .get("version")
                        .asLong();

        MvcResult resumedRes =
                mockMvc.perform(
                                withCsrf(
                                        post("/api/requests/" + requestId + "/status")
                                                .contextPath("/api")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        "{\"status\":\"in_progress\",\"version\":"
                                                                + currentVersion
                                                                + "}"),
                                        tech1))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("in_progress"))
                        .andReturn();
        currentVersion =
                objectMapper
                        .readTree(resumedRes.getResponse().getContentAsString())
                        .get("version")
                        .asLong();

        MvcResult doneRes =
                mockMvc.perform(
                                withCsrf(
                                        post("/api/requests/" + requestId + "/status")
                                                .contextPath("/api")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        "{\"status\":\"done\",\"version\":"
                                                                + currentVersion
                                                                + "}"),
                                        tech1))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("done"))
                        .andReturn();
        currentVersion =
                objectMapper
                        .readTree(doneRes.getResponse().getContentAsString())
                        .get("version")
                        .asLong();

        // S10: Cannot PATCH or assign when request is DONE
        mockMvc.perform(
                        withCsrf(
                                patch("/api/requests/" + requestId)
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"internal_notes\":\"too late\",\"version\":"
                                                        + currentVersion
                                                        + "}"),
                                manager))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Cannot modify a completed request"));

        mockMvc.perform(
                        withCsrf(
                                post("/api/requests/" + requestId + "/assign")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"technician_id\":\""
                                                        + tech1Id
                                                        + "\",\"version\":"
                                                        + currentVersion
                                                        + "}"),
                                manager))
                .andExpect(status().isBadRequest());

        // Audit log for manager includes request_created + subsequent actions
        mockMvc.perform(
                        withSession(
                                get("/api/requests/" + requestId + "/audit").contextPath("/api"),
                                manager))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(7)))
                .andExpect(jsonPath("$[0].actor.full_name").isNotEmpty());

        // H-1: Delete request writes immutable SystemAuditLog snapshot
        mockMvc.perform(
                        withCsrf(
                                delete("/api/requests/" + deletableRequestId).contextPath("/api"),
                                manager))
                .andExpect(status().isNoContent());

        assertThat(
                        systemAuditLogRepository.findAllByEntityTypeAndEntityIdOrderByCreatedAtDesc(
                                "repair_request", UUID.fromString(deletableRequestId)))
                .hasSize(1)
                .allSatisfy(
                        log -> {
                            assertThat(log.getAction()).isEqualTo("request_deleted");
                            assertThat(log.getSnapshot()).contains("Пресс гидравлический");
                        });

        // Mark all notifications read
        mockMvc.perform(withCsrf(post("/api/notifications/read-all").contextPath("/api"), manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(
                        withSession(
                                get("/api/notifications/unread-count").contextPath("/api"),
                                manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(0));
    }

    private AuthSession loginAndGetSession(String email, String password) throws Exception {
        MvcResult result =
                mockMvc.perform(
                                post("/api/auth/login")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\":\""
                                                        + email
                                                        + "\",\"password\":\""
                                                        + password
                                                        + "\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.user.email").value(email))
                        .andExpect(jsonPath("$.token").doesNotExist())
                        .andReturn();
        return extractSession(result);
    }

    private AuthSession extractSession(MvcResult result) {
        AuthSession session = extractSessionWithoutJson(result);
        JsonNode json;
        try {
            json = objectMapper.readTree(result.getResponse().getContentAsString());
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        assertThat(json.has("token")).isFalse();
        return session;
    }

    private AuthSession extractSessionWithoutJson(MvcResult result) {
        List<String> setCookies = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        Cookie sessionCookie = null;
        Cookie xsrfCookie = null;
        for (String header : setCookies) {
            String firstPart = header.split(";", 2)[0];
            int eq = firstPart.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = firstPart.substring(0, eq).trim();
            String value = firstPart.substring(eq + 1).trim();
            if (SESSION_COOKIE.equals(name)) {
                sessionCookie = new Cookie(name, value);
                assertThat(header).containsIgnoringCase("HttpOnly");
                assertThat(header).containsIgnoringCase("SameSite=Strict");
            } else if (XSRF_COOKIE.equals(name)) {
                xsrfCookie = new Cookie(name, value);
            }
        }
        assertThat(sessionCookie).isNotNull();
        assertThat(xsrfCookie).isNotNull();
        return new AuthSession(sessionCookie, xsrfCookie);
    }

    private MockHttpServletRequestBuilder withSession(
            MockHttpServletRequestBuilder builder, AuthSession session) {
        return builder.cookie(session.sessionCookie(), session.xsrfCookie());
    }

    private MockHttpServletRequestBuilder withCsrf(
            MockHttpServletRequestBuilder builder, AuthSession session) {
        return builder.cookie(session.sessionCookie(), session.xsrfCookie())
                .header(XSRF_HEADER, session.xsrfCookie().getValue());
    }

    private static byte[] createValidPng() {
        try {
            BufferedImage img = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to generate test PNG", ex);
        }
    }

    private record AuthSession(Cookie sessionCookie, Cookie xsrfCookie) {}
}
