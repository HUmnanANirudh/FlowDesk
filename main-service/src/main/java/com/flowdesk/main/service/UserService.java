package com.flowdesk.main.service;

import com.flowdesk.main.domain.Role;
import com.flowdesk.main.domain.User;
import com.flowdesk.main.repo.RefreshTokenRepository;
import com.flowdesk.main.repo.UserRepository;
import com.flowdesk.main.security.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final RefreshTokenRepository refreshTokens;

    public UserService(UserRepository users, PasswordEncoder encoder, RefreshTokenRepository refreshTokens) {
        this.users = users;
        this.encoder = encoder;
        this.refreshTokens = refreshTokens;
    }

    @Transactional
    public User create(CurrentUser admin, String email, String fullName, String password, Role role) {
        String normalized = AuthService.normalize(email);
        if (users.existsByTenantIdAndEmail(admin.tenantId(), normalized)) {
            throw ApiException.conflict("A user with e-mail " + normalized + " already exists in this tenant");
        }
        return users.save(new User(admin.tenantId(), normalized, encoder.encode(password), fullName, role));
    }

    @Transactional(readOnly = true)
    public List<User> list(CurrentUser admin) {
        return users.findAllByTenantIdOrderByFullName(admin.tenantId());
    }

    /**
     * Changes a user's role and/or active flag. Both take effect on the user's very next request
     * (the role is read from the database per request). Deactivating also revokes their sessions.
     * Admins can't change themselves, so a tenant can never lock out its last admin.
     */
    @Transactional
    public User update(CurrentUser admin, UUID userId, Role newRole, Boolean active) {
        if (newRole == null && active == null) {
            throw ApiException.badRequest("Nothing to update: provide role and/or active");
        }
        if (userId.equals(admin.userId())) {
            throw ApiException.badRequest("You cannot change your own role or status");
        }
        User user = users.findByIdAndTenantId(userId, admin.tenantId())
                .orElseThrow(() -> ApiException.notFound("User"));
        if (newRole != null) {
            user.changeRole(newRole);
        }
        if (active != null && active != user.isActive()) {
            user.setActive(active);
            if (!active) {
                user.invalidateTokens();
                refreshTokens.revokeAllForUser(user.getId(), Instant.now());
            }
        }
        return users.save(user);
    }
}
