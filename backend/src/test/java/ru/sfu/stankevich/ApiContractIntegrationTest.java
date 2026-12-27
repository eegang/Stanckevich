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
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class ApiContractIntegrationTest extends AbstractIntegrationTest {

    private static final String SESSION_COOKIE = "stankevich_session";
    private static final String XSRF_COOKIE = "XSRF-TOKEN";
    private static final String XSRF_HEADER = "X-XSRF-TOKEN";

    private static final byte[] VALID_PNG_HEADER =
            new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    @Autowired private MockMvc mockMvc;

    @Autowired private ObjectMapper objectMapper;

    @Test
    void healthOpenApiAndMvcErrorCodesWorkCorrectly() throws Exception {
        mockMvc.perform(get("/api/health").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.database").value("connected"));

        mockMvc.perform(get("/api/v3/api-docs").contextPath("/api"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists())
                .andExpect(jsonPath("$.paths").exists());

        AuthSession manager = loginAndGetSession("manager@test.com", "password123");

        // H1: Non-existent route -> 404 (not 500)
        mockMvc.perform(withSession(get("/api/nonexistent-endpoint").contextPath("/api"), manager))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        // H1: Unsupported HTTP method -> 405 (not 500)
        mockMvc.perform(withCsrf(delete("/api/health").contextPath("/api"), manager))
                .andExpect(status().isMethodNotAllowed())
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
    void cookieOnlyAuthCsrfRevocationUserManagementAndMinimalTechnicians() throws Exception {
        // Unauthenticated -> 401
        mockMvc.perform(get("/api/auth/me").contextPath("/api"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").isNotEmpty());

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

        // S1: Cookie-only login returns user without token field, sets HttpOnly cookie + XSRF
        AuthSession manager = loginAndGetSession("manager@test.com", "password123");
        AuthSession tech = loginAndGetSession("tech1@test.com", "password123");
        AuthSession client = loginAndGetSession("client@test.com", "password123");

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

        // P1/S1: Registering with role=manager yields role=client, sets cookies, NO token in JSON
        MvcResult regRes =
                mockMvc.perform(
                                post("/api/auth/register")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                {
                                  "email": "attacker@test.com",
                                  "password": "password123",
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

        // S1: Logout without CSRF header rejected -> 403
        mockMvc.perform(withSession(post("/api/auth/logout").contextPath("/api"), regSession))
                .andExpect(status().isForbidden());

        // S1: Logout with CSRF succeeds (204) and immediately revokes the cookie (401 on reuse!)
        mockMvc.perform(withCsrf(post("/api/auth/logout").contextPath("/api"), regSession))
                .andExpect(status().isNoContent());

        mockMvc.perform(withSession(get("/api/auth/me").contextPath("/api"), regSession))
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
                                  "password": "password123",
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

        // H3 & S11 & S1: Manager creates a new user, user logs in, manager deactivates -> revoked!
        mockMvc.perform(
                        withCsrf(
                                post("/api/users")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                {
                                  "email": "blocked@test.com",
                                  "password": "password123",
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
                                  "password": "password123",
                                  "full_name": "Новый Техник",
                                  "role": "technician",
                                  "phone": "+7-900-000-00-00"
                                }
                                """),
                                        manager))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.role").value("technician"))
                        .andExpect(jsonPath("$.is_active").value(true))
                        .andReturn();

        String createdUserId =
                objectMapper
                        .readTree(createdUserRes.getResponse().getContentAsString())
                        .get("id")
                        .asText();

        AuthSession newTechSession = loginAndGetSession("newtech@test.com", "password123");

        mockMvc.perform(
                        withCsrf(
                                patch("/api/users/" + createdUserId)
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"is_active\":false,\"role\":\"client\"}"),
                                manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.is_active").value(false))
                .andExpect(jsonPath("$.role").value("client"));

        // S1: Existing cookie immediately revoked after deactivation/role change
        mockMvc.perform(withSession(get("/api/auth/me").contextPath("/api"), newTechSession))
                .andExpect(status().isUnauthorized());

        // L2: Disabled account login returns unified 401 Invalid credentials (not 403)
        mockMvc.perform(
                        post("/api/auth/login")
                                .contextPath("/api")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {"email":"newtech@test.com","password":"password123"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid credentials"));

        // Manager cannot disable or demote self
        mockMvc.perform(
                        withCsrf(
                                patch("/api/users/22222222-2222-2222-2222-222222222222")
                                        .contextPath("/api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"is_active\":false}"),
                                manager))
                .andExpect(status().isBadRequest());
    }

    @Test
    void fullRequestLifecycleAndSecurityAuditHardeningChecks() throws Exception {
        AuthSession client = loginAndGetSession("client@test.com", "password123");
        AuthSession manager = loginAndGetSession("manager@test.com", "password123");
        AuthSession tech1 = loginAndGetSession("tech1@test.com", "password123");
        AuthSession tech2 = loginAndGetSession("tech2@test.com", "password123");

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

        // Reuse same serial_number without unique constraint error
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
                .andExpect(jsonPath("$.serial_number").value(org.hamcrest.Matchers.nullValue()));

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

        // 2. S5: /requests/report restricted to MANAGER only; 403 for CLIENT/TECHNICIAN
        mockMvc.perform(withSession(get("/api/requests/report").contextPath("/api"), client))
                .andExpect(status().isForbidden());

        mockMvc.perform(withSession(get("/api/requests/report").contextPath("/api"), tech1))
                .andExpect(status().isForbidden());

        mockMvc.perform(withSession(get("/api/requests/report").contextPath("/api"), manager))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.total").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));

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

        // L2: Unassigned tech2 gets 404 (not 403, preventing UUID existence probing)
        mockMvc.perform(withSession(get("/api/requests/" + requestId).contextPath("/api"), tech2))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Request not found"));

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

        // 5. H1 missing part -> 400; S8 polyglot .html filename normalized to .pdf; auth download
        mockMvc.perform(
                        withCsrf(
                                multipart("/api/requests/" + requestId + "/upload")
                                        .contextPath("/api"),
                                client))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        MockMultipartFile polyglotPdf =
                new MockMultipartFile(
                        "file",
                        "act.html",
                        "application/pdf",
                        "%PDF-1.7<html><script>alert(1)</script></html>"
                                .getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(
                        withCsrf(
                                multipart("/api/requests/" + requestId + "/upload")
                                        .file(polyglotPdf)
                                        .contextPath("/api"),
                                client))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.file_name").value("act.pdf"));

        MockMultipartFile pngFile =
                new MockMultipartFile("file", "photo.png", "image/png", VALID_PNG_HEADER);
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

        // Foreign technician download -> 403
        mockMvc.perform(withSession(get("/api" + uploadedUrl).contextPath("/api"), tech2))
                .andExpect(status().isForbidden());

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
        JsonNode json;
        try {
            json = objectMapper.readTree(result.getResponse().getContentAsString());
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        assertThat(json.has("token")).isFalse();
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

    private record AuthSession(Cookie sessionCookie, Cookie xsrfCookie) {}
}
