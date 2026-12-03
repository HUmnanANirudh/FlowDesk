package com.flowdesk.main.web;

import com.flowdesk.main.security.CurrentUser;
import com.flowdesk.main.service.AuthService;
import com.flowdesk.main.web.Dtos.AuthResponse;
import com.flowdesk.main.web.Dtos.LoginRequest;
import com.flowdesk.main.web.Dtos.RefreshRequest;
import com.flowdesk.main.web.Dtos.RegisterTenantRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Auth")
public class AuthController {

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @Operation(summary = "Create a tenant and its first admin; returns tokens for that admin")
    @PostMapping("/register-tenant")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse registerTenant(@Valid @RequestBody RegisterTenantRequest body) {
        return AuthResponse.of(auth.registerTenant(body.tenantName(), body.slug(), body.adminEmail(),
                body.adminFullName(), body.password()));
    }

    @Operation(summary = "Log in to a tenant: short-lived access JWT (tenant_id, role claims) + rotating refresh token")
    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest body) {
        return AuthResponse.of(auth.login(body.tenantSlug(), body.email(), body.password()));
    }

    @Operation(summary = "Exchange a refresh token for a new access + refresh token (the old refresh token dies)")
    @PostMapping("/refresh")
    public AuthResponse refresh(@Valid @RequestBody RefreshRequest body) {
        return AuthResponse.of(auth.refresh(body.refreshToken()));
    }

    @Operation(summary = "Sign out everywhere: invalidates all of the caller's access and refresh tokens immediately")
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @SecurityRequirement(name = "bearer")
    public void logout(@AuthenticationPrincipal Jwt jwt) {
        auth.logout(CurrentUser.from(jwt));
    }
}
