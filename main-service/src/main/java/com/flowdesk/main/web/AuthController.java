package com.flowdesk.main.web;

import com.flowdesk.main.service.AuthService;
import com.flowdesk.main.web.Dtos.AuthResponse;
import com.flowdesk.main.web.Dtos.LoginRequest;
import com.flowdesk.main.web.Dtos.RegisterTenantRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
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

    @Operation(summary = "Create a tenant and its first admin; returns a JWT for that admin")
    @PostMapping("/register-tenant")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse registerTenant(@Valid @RequestBody RegisterTenantRequest body) {
        var s = auth.registerTenant(body.tenantName(), body.slug(), body.adminEmail(),
                body.adminFullName(), body.password());
        return AuthResponse.of(s.token(), s.expiresInSeconds(), s.user());
    }

    @Operation(summary = "Log in to a tenant; the JWT carries tenant_id and role claims")
    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest body) {
        var s = auth.login(body.tenantSlug(), body.email(), body.password());
        return AuthResponse.of(s.token(), s.expiresInSeconds(), s.user());
    }
}
