package com.flowdesk.main;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Boots the full app on in-memory H2 (PostgreSQL mode, real Flyway migrations) and offers tiny API helpers. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"h2", "test"})
@Import(TestNotificationConfig.class)
@ContextConfiguration(initializers = ApiTestSupport.PrivateDatabase.class)
public abstract class ApiTestSupport {

    /**
     * Gives every Spring context its own in-memory database. Test contexts are cached and stay alive
     * for the whole run; if they shared one database, the outbox relay of an idle cached context
     * would pick up rows created by the running test and deliver them with the wrong fake client.
     */
    public static class PrivateDatabase implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext ctx) {
            TestPropertyValues.of("spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID()
                    + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1").applyTo(ctx);
        }
    }

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected ObjectMapper json;
    @Autowired
    protected RecordingNotificationClient notifications;

    @BeforeEach
    void resetNotifications() {
        notifications.reset();
    }

    /** A freshly created tenant with one user per role. */
    public record Tenant(String slug, String adminToken, String managerToken, String employeeToken,
                         UUID adminId, UUID managerId, UUID employeeId, String employeeEmail) {
    }

    protected ResultActions post(String url, String token, Object body) throws Exception {
        var req = MockMvcRequestBuilders.post(url).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (token != null) req.header("Authorization", "Bearer " + token);
        return mvc.perform(req);
    }

    protected ResultActions patch(String url, String token, Object body) throws Exception {
        var req = MockMvcRequestBuilders.patch(url).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body));
        if (token != null) req.header("Authorization", "Bearer " + token);
        return mvc.perform(req);
    }

    protected ResultActions get(String url, String token) throws Exception {
        var req = MockMvcRequestBuilders.get(url);
        if (token != null) req.header("Authorization", "Bearer " + token);
        return mvc.perform(req);
    }

    protected JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    protected Tenant newTenant() throws Exception {
        String slug = "t" + UUID.randomUUID().toString().substring(0, 8);
        var reg = body(post("/api/auth/register-tenant", null, Map.of(
                "tenantName", "Tenant " + slug, "slug", slug, "adminEmail", "admin@" + slug + ".com",
                "adminFullName", "Admin", "password", "password123")).andExpect(status().isCreated()));
        String admin = reg.get("accessToken").asText();
        UUID adminId = UUID.fromString(reg.get("userId").asText());

        UUID managerId = createUser(admin, "manager@" + slug + ".com", "MANAGER");
        String employeeEmail = "emp@" + slug + ".com";
        UUID employeeId = createUser(admin, employeeEmail, "EMPLOYEE");
        return new Tenant(slug, admin, login(slug, "manager@" + slug + ".com"), login(slug, employeeEmail),
                adminId, managerId, employeeId, employeeEmail);
    }

    protected UUID createUser(String adminToken, String email, String role) throws Exception {
        var res = post("/api/users", adminToken, Map.of("email", email, "fullName", role + " User",
                "password", "password123", "role", role)).andExpect(status().isCreated());
        return UUID.fromString(body(res).get("id").asText());
    }

    protected String login(String slug, String email) throws Exception {
        return body(post("/api/auth/login", null, Map.of("tenantSlug", slug, "email", email,
                "password", "password123")).andExpect(status().isOk())).get("accessToken").asText();
    }

    protected String submitLeave(String token) throws Exception {
        return body(post("/api/requests", token, Map.of("type", "LEAVE", "title", "Holiday",
                "startDate", "2030-01-10", "endDate", "2030-01-15")).andExpect(status().isCreated()))
                .get("id").asText();
    }
}
