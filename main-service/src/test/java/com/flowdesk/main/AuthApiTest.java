package com.flowdesk.main;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowdesk.main.security.JwtProperties;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import javax.crypto.spec.SecretKeySpec;

class AuthApiTest extends ApiTestSupport {

    @Autowired
    JwtProperties jwtProps;

    @Test
    void registerTenantReturnsAdminTokenWithTenantAndRoleClaims() throws Exception {
        var t = newTenant();
        String payload = new String(Base64.getUrlDecoder().decode(t.adminToken().split("\\.")[1]));
        var claims = json.readTree(payload);

        assertThat(claims.get("role").asText()).isEqualTo("ADMIN");
        assertThat(claims.get("tenant_id").asText()).isNotBlank();
        assertThat(claims.get("sub").asText()).isEqualTo(t.adminId().toString());
    }

    @Test
    void duplicateTenantSlugIsConflict() throws Exception {
        var t = newTenant();
        post("/api/auth/register-tenant", null, Map.of("tenantName", "X", "slug", t.slug(),
                "adminEmail", "x@x.com", "adminFullName", "X", "password", "password123"))
                .andExpect(status().isConflict());
    }

    @Test
    void invalidRegistrationIsRejectedWithFieldErrors() throws Exception {
        post("/api/auth/register-tenant", null, Map.of("tenantName", "X", "slug", "a b",
                "adminEmail", "not-an-email", "adminFullName", "X", "password", "short"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.slug").exists())
                .andExpect(jsonPath("$.errors.adminEmail").exists())
                .andExpect(jsonPath("$.errors.password").exists());
    }

    @Test
    void loginFailsWithSameErrorForWrongPasswordUnknownUserAndUnknownTenant() throws Exception {
        var t = newTenant();
        post("/api/auth/login", null, Map.of("tenantSlug", t.slug(), "email", t.employeeEmail(), "password", "wrong-pass"))
                .andExpect(status().isUnauthorized());
        post("/api/auth/login", null, Map.of("tenantSlug", t.slug(), "email", "ghost@x.com", "password", "password123"))
                .andExpect(status().isUnauthorized());
        post("/api/auth/login", null, Map.of("tenantSlug", "nope-tenant", "email", t.employeeEmail(), "password", "password123"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void sameEmailCanExistInDifferentTenants() throws Exception {
        var a = newTenant();
        var b = newTenant();
        createUser(a.adminToken(), "shared@example.com", "EMPLOYEE");
        createUser(b.adminToken(), "shared@example.com", "EMPLOYEE");
    }

    @Test
    void protectedEndpointsRequireAToken() throws Exception {
        get("/api/requests", null).andExpect(status().isUnauthorized());
        get("/api/users", null).andExpect(status().isUnauthorized());
        get("/api/requests", "garbage.token.value").andExpect(status().isUnauthorized());
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() throws Exception {
        var t = newTenant();
        var forgedKey = new SecretKeySpec("a-completely-different-32-byte-secret!!".getBytes(), "HmacSHA256");
        var now = Instant.now();
        String forged = new NimbusJwtEncoder(new ImmutableSecret<>(forgedKey)).encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().subject(t.adminId().toString()).issuedAt(now).expiresAt(now.plusSeconds(60))
                        .claim("tenant_id", java.util.UUID.randomUUID().toString()).claim("role", "ADMIN")
                        .claim("email", "a@b.com").build())).getTokenValue();

        get("/api/requests", forged).andExpect(status().isUnauthorized());
    }

    @Test
    void expiredTokenIsRejected() throws Exception {
        var t = newTenant();
        var key = new SecretKeySpec(jwtProps.secret().getBytes(), "HmacSHA256");
        var past = Instant.now().minusSeconds(3600);
        String expired = new NimbusJwtEncoder(new ImmutableSecret<>(key)).encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().subject(t.adminId().toString()).issuedAt(past).expiresAt(past.plusSeconds(60))
                        .claim("tenant_id", java.util.UUID.randomUUID().toString()).claim("role", "ADMIN")
                        .claim("email", "a@b.com").build())).getTokenValue();

        get("/api/requests", expired).andExpect(status().isUnauthorized());
    }

    @Test
    void healthEndpointIsPublic() throws Exception {
        get("/actuator/health", null).andExpect(status().isOk());
    }
}
