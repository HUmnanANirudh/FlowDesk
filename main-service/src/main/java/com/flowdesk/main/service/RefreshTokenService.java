package com.flowdesk.main.service;

import com.flowdesk.main.domain.RefreshToken;
import com.flowdesk.main.domain.User;
import com.flowdesk.main.repo.RefreshTokenRepository;
import com.flowdesk.main.security.JwtProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Issues opaque refresh tokens. Only a SHA-256 hash is stored, so a database leak can't be replayed. */
@Service
public class RefreshTokenService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final RefreshTokenRepository tokens;
    private final JwtProperties props;

    public RefreshTokenService(RefreshTokenRepository tokens, JwtProperties props) {
        this.tokens = tokens;
        this.props = props;
    }

    /** Starts a new token family (a fresh login). Returns the raw token — shown to the client once. */
    public String startFamily(User user) {
        return issue(user, UUID.randomUUID());
    }

    /** Issues the next token in an existing family (a rotation). */
    public String issue(User user, UUID familyId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tokens.save(new RefreshToken(user.getId(), user.getTenantId(), familyId, hash(raw),
                Instant.now().plus(props.refreshTtl())));
        return raw;
    }

    public static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
