package com.flowdesk.main.service;

import com.flowdesk.main.domain.Role;
import com.flowdesk.main.domain.User;
import com.flowdesk.main.repo.UserRepository;
import com.flowdesk.main.security.CurrentUser;
import java.util.List;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository users;
    private final PasswordEncoder encoder;

    public UserService(UserRepository users, PasswordEncoder encoder) {
        this.users = users;
        this.encoder = encoder;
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
}
