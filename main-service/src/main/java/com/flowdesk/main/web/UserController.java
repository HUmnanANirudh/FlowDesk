package com.flowdesk.main.web;

import com.flowdesk.main.security.CurrentUser;
import com.flowdesk.main.service.UserService;
import com.flowdesk.main.web.Dtos.CreateUserRequest;
import com.flowdesk.main.web.Dtos.UpdateUserRequest;
import com.flowdesk.main.web.Dtos.UserResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Users (admin)")
@SecurityRequirement(name = "bearer")
public class UserController {

    private final UserService users;

    public UserController(UserService users) {
        this.users = users;
    }

    @Operation(summary = "Add an employee, manager or admin to the caller's tenant")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateUserRequest body) {
        return UserResponse.of(users.create(CurrentUser.from(jwt), body.email(), body.fullName(),
                body.password(), body.role()));
    }

    @Operation(summary = "List users in the caller's tenant")
    @GetMapping
    public List<UserResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return users.list(CurrentUser.from(jwt)).stream().map(UserResponse::of).toList();
    }

    @Operation(summary = "Change a user's role or deactivate/reactivate them; takes effect on their next request")
    @PatchMapping("/{id}")
    public UserResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                               @RequestBody UpdateUserRequest body) {
        return UserResponse.of(users.update(CurrentUser.from(jwt), id, body.role(), body.active()));
    }
}
