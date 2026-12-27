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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

class ApiContractIntegrationTest extends AbstractIntegrationTest {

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

        String managerToken = loginAndGetToken("manager@test.com", "password123");

        // H1: Non-existent route -> 404 (not 500)
        mockMvc.perform(
                        get("/api/nonexistent-endpoint")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        // H1: Unsupported HTTP method -> 405 (not 500)
        mockMvc.perform(
                        delete("/api/health")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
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
    void authContractP1P2AndH3UserManagementFixes() throws Exception {
        // Unauthenticated -> 401 with {"detail": "..."}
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

        // Demo user login succeeds
        String managerToken = loginAndGetToken("manager@test.com", "password123");
        String techToken = loginAndGetToken("tech1@test.com", "password123");
        String clientToken = loginAndGetToken("client@test.com", "password123");

        // /auth/me returns snake_case fields
        mockMvc.perform(
                        get("/api/auth/me")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("client@test.com"))
                .andExpect(jsonPath("$.full_name").value("Петров Алексей"))
                .andExpect(jsonPath("$.role").value("client"))
                .andExpect(jsonPath("$.is_active").value(true));

        // P1: Registering with role=manager must still yield role=client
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
                .andExpect(jsonPath("$.token").isNotEmpty());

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
        mockMvc.perform(
                        get("/api/users")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Access denied"));

        mockMvc.perform(
                        get("/api/users")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].email").value("tech1@test.com"));

        mockMvc.perform(
                        get("/api/users")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.length()")
                                .value(org.hamcrest.Matchers.greaterThanOrEqualTo(4)));

        // /users/technicians blocked for client (403), allowed for manager
        mockMvc.perform(
                        get("/api/users/technicians")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                        get("/api/users/technicians")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // H3: Manager creates a new technician via POST /api/users, then updates via PATCH
        mockMvc.perform(
                        post("/api/users")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {
                                  "email": "blocked@test.com",
                                  "password": "password123",
                                  "full_name": "Client Attempt",
                                  "role": "technician"
                                }
                                """))
                .andExpect(status().isForbidden());

        MvcResult createdUserRes =
                mockMvc.perform(
                                post("/api/users")
                                        .contextPath("/api")
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken)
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
                                """))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.role").value("technician"))
                        .andExpect(jsonPath("$.is_active").value(true))
                        .andReturn();

        String createdUserId =
                objectMapper
                        .readTree(createdUserRes.getResponse().getContentAsString())
                        .get("id")
                        .asText();

        mockMvc.perform(
                        patch("/api/users/" + createdUserId)
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"is_active\":false,\"role\":\"client\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.is_active").value(false))
                .andExpect(jsonPath("$.role").value("client"));

        // Manager cannot disable or demote self
        mockMvc.perform(
                        patch("/api/users/22222222-2222-2222-2222-222222222222")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"is_active\":false}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void fullRequestLifecycleAndP3ThroughM5Fixes() throws Exception {
        String clientToken = loginAndGetToken("client@test.com", "password123");
        String managerToken = loginAndGetToken("manager@test.com", "password123");
        String tech1Token = loginAndGetToken("tech1@test.com", "password123");
        String tech2Token = loginAndGetToken("tech2@test.com", "password123");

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
                        post("/api/requests")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(createBody))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                        post("/api/requests")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tech1Token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(createBody))
                .andExpect(status().isForbidden());

        // Client creates request with serial_number and Idempotency-Key
        MvcResult createRes =
                mockMvc.perform(
                                post("/api/requests")
                                        .contextPath("/api")
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken)
                                        .header("Idempotency-Key", "it-key-001")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(createBody))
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
                        post("/api/requests")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken)
                                .header("Idempotency-Key", "it-key-001")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(requestId));

        // Reusing Idempotency-Key with different payload -> 409 Conflict
        mockMvc.perform(
                        post("/api/requests")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken)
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
                                """))
                .andExpect(status().isConflict());

        // Reuse same serial_number without unique constraint error
        mockMvc.perform(
                        post("/api/requests")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken)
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
                                """))
                .andExpect(status().isCreated());

        // Optional serial_number (null)
        mockMvc.perform(
                        post("/api/requests")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {
                                  "machine_name": "Пресс гидравлический",
                                  "machine_type": "Пресс",
                                  "description": "Падение давления масла",
                                  "contact_person": "Петров Алексей"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.serial_number").value(org.hamcrest.Matchers.nullValue()));

        // Manager unread-count returns bare number >= 3 and /notifications respects SQL limit (M3)
        MvcResult unreadRes =
                mockMvc.perform(
                                get("/api/notifications/unread-count")
                                        .contextPath("/api")
                                        .header(
                                                HttpHeaders.AUTHORIZATION,
                                                "Bearer " + managerToken))
                        .andExpect(status().isOk())
                        .andReturn();
        long unreadCount = Long.parseLong(unreadRes.getResponse().getContentAsString().trim());
        assertThat(unreadCount).isGreaterThanOrEqualTo(3);

        mockMvc.perform(
                        get("/api/notifications")
                                .contextPath("/api")
                                .param("limit", "1")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        // 2. List, search (including machine_type & unassigned filter), workload, stats, and P5
        mockMvc.perform(
                        get("/api/requests")
                                .contextPath("/api")
                                .param("page", "1")
                                .param("limit", "10")
                                .param("status", "new")
                                .param("search", "16K20")
                                .param("unassigned", "true")
                                .param("sort", "machine_name")
                                .param("order", "asc")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.meta.page").value(1))
                .andExpect(jsonPath("$.meta.limit").value(10))
                .andExpect(jsonPath("$.meta.total").value(2));

        // Search by machine_type (FR-04) and escaped '%' wildcard
        mockMvc.perform(
                        get("/api/requests")
                                .contextPath("/api")
                                .param("search", "Пресс")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.total").value(1));

        mockMvc.perform(
                        get("/api/requests")
                                .contextPath("/api")
                                .param("search", "%")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.total").value(0));

        // Workload endpoint for manager; 403 for client
        mockMvc.perform(
                        get("/api/requests/workload")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        mockMvc.perform(
                        get("/api/requests/workload")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                        get("/api/requests")
                                .contextPath("/api")
                                .param("sort", "password_hash")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid sort field"));

        mockMvc.perform(
                        get("/api/requests/stats")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.new").value(3))
                .andExpect(jsonPath("$.in_progress").value(0))
                .andExpect(jsonPath("$.paused").value(0))
                .andExpect(jsonPath("$.done").value(0));

        // 3. Manager assigns tech1 -> status becomes in_progress and version increments
        mockMvc.perform(
                        post("/api/requests/" + requestId + "/assign")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"technician_id\":\"" + tech1Id + "\",\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("in_progress"))
                .andExpect(jsonPath("$.assigned_to").value(tech1Id))
                .andExpect(jsonPath("$.assigned_technician_name").value("Иванов Игорь"));

        // M1: Stale version on PATCH returns 409 Conflict
        mockMvc.perform(
                        patch("/api/requests/" + requestId)
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"internal_notes\":\"stale\",\"version\":0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Request was modified by another user"));

        // Unassigned tech2 gets 403
        mockMvc.perform(
                        get("/api/requests/" + requestId)
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tech2Token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Access denied"));

        // P3: PATCH cannot bypass state machine
        mockMvc.perform(
                        patch("/api/requests/" + requestId)
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"status\":\"new\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid status transition"));

        mockMvc.perform(
                        patch("/api/requests/" + requestId)
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"internal_notes\":\"Проверить подшипник\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.internal_notes").value("Проверить подшипник"));

        // P1.1: Client must NOT see internal_notes or audit_logs
        mockMvc.perform(
                        get("/api/requests/" + requestId)
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.internal_notes").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.audit_logs.length()").value(0));

        mockMvc.perform(
                        get("/api/requests/" + requestId + "/audit")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isForbidden());

        // 4. Comments: internal comment hidden from client
        mockMvc.perform(
                        post("/api/requests/" + requestId + "/comments")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tech1Token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {"request_id":"%s","body":"Внутренняя заметка","is_internal":true}
                                """
                                                .formatted(requestId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.is_internal").value(true));

        mockMvc.perform(
                        post("/api/requests/" + requestId + "/comments")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tech1Token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {"request_id":"%s","body":"Приступили к диагностике","is_internal":false}
                                """
                                                .formatted(requestId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.is_internal").value(false));

        mockMvc.perform(
                        get("/api/requests/" + requestId + "/comments")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].body").value("Приступили к диагностике"));

        // 5. H1 missing multipart part -> 400; P0.2/P6 upload MIME + magic bytes + auth download
        mockMvc.perform(
                        multipart("/api/requests/" + requestId + "/upload")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        MockMultipartFile badFile =
                new MockMultipartFile("file", "malware.txt", "text/plain", "hello".getBytes());
        mockMvc.perform(
                        multipart("/api/requests/" + requestId + "/upload")
                                .file(badFile)
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Unsupported file type"));

        MockMultipartFile pngFile =
                new MockMultipartFile("file", "photo.png", "image/png", VALID_PNG_HEADER);
        MvcResult uploadRes =
                mockMvc.perform(
                                multipart("/api/requests/" + requestId + "/upload")
                                        .file(pngFile)
                                        .contextPath("/api")
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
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
        mockMvc.perform(
                        get("/api" + uploadedUrl)
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tech2Token))
                .andExpect(status().isForbidden());

        // Authorized client download -> 200 with security headers
        mockMvc.perform(
                        get("/api" + uploadedUrl)
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        // 6. Status transitions + P4 assign on DONE
        mockMvc.perform(
                        post("/api/requests/" + requestId + "/status")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tech1Token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"status\":\"paused\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Pause comment is required"));

        mockMvc.perform(
                        post("/api/requests/" + requestId + "/status")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tech1Token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"status\":\"paused\",\"comment\":\"Ожидаем подшипник\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("paused"));

        mockMvc.perform(
                        post("/api/requests/" + requestId + "/status")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tech1Token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"status\":\"in_progress\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("in_progress"));

        mockMvc.perform(
                        post("/api/requests/" + requestId + "/status")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tech1Token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"status\":\"done\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("done"));

        // P4: Cannot assign technician when request is DONE
        mockMvc.perform(
                        post("/api/requests/" + requestId + "/assign")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"technician_id\":\"" + tech1Id + "\"}"))
                .andExpect(status().isBadRequest());

        // Audit log for manager includes request_created + subsequent actions
        mockMvc.perform(
                        get("/api/requests/" + requestId + "/audit")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(7)))
                .andExpect(jsonPath("$[0].actor.full_name").isNotEmpty());

        // Mark all notifications read
        mockMvc.perform(
                        post("/api/notifications/read-all")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(
                        get("/api/notifications/unread-count")
                                .contextPath("/api")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(0));
    }

    private String loginAndGetToken(String email, String password) throws Exception {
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
                        .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return json.get("token").asText();
    }
}
