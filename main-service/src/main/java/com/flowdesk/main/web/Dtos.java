package com.flowdesk.main.web;

import com.flowdesk.main.domain.ApprovalRequest;
import com.flowdesk.main.domain.AuditLog;
import com.flowdesk.main.domain.RequestStatus;
import com.flowdesk.main.domain.RequestType;
import com.flowdesk.main.domain.Role;
import com.flowdesk.main.domain.User;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Request/response bodies for the REST API. */
public final class Dtos {

    private Dtos() {
    }

    public record RegisterTenantRequest(
            @NotBlank @Size(max = 200) String tenantName,
            @NotBlank @Pattern(regexp = "^[a-zA-Z0-9-]{3,50}$",
                    message = "must be 3-50 letters, digits or dashes") String slug,
            @NotBlank @Email String adminEmail,
            @NotBlank @Size(max = 200) String adminFullName,
            @NotBlank @Size(min = 8, max = 72) String password) {
    }

    public record LoginRequest(@NotBlank String tenantSlug, @NotBlank String email, @NotBlank String password) {
    }

    public record RefreshRequest(@NotBlank String refreshToken) {
    }

    public record AuthResponse(String accessToken, String tokenType, long expiresInSeconds, String refreshToken,
                               UUID tenantId, UUID userId, Role role) {
        public static AuthResponse of(com.flowdesk.main.service.AuthService.Session s) {
            return new AuthResponse(s.accessToken(), "Bearer", s.expiresInSeconds(), s.refreshToken(),
                    s.user().getTenantId(), s.user().getId(), s.user().getRole());
        }
    }

    /** At least one field must be set. */
    public record UpdateUserRequest(Role role, Boolean active) {
    }

    public record CreateUserRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(max = 200) String fullName,
            @NotBlank @Size(min = 8, max = 72) String password,
            @NotNull Role role) {
    }

    public record UserResponse(UUID id, String email, String fullName, Role role, boolean active,
                               Instant createdAt) {
        public static UserResponse of(User u) {
            return new UserResponse(u.getId(), u.getEmail(), u.getFullName(), u.getRole(), u.isActive(),
                    u.getCreatedAt());
        }
    }

    public record CreateRequestBody(
            @NotNull RequestType type,
            @NotBlank @Size(max = 200) String title,
            @Size(max = 2000) String description,
            @DecimalMax("9999999999.99") BigDecimal amount,
            LocalDate startDate,
            LocalDate endDate) {
    }

    public record DecisionBody(@Size(max = 1000) String comment) {
    }

    public record RequestResponse(UUID id, RequestType type, String title, String description,
                                  BigDecimal amount, LocalDate startDate, LocalDate endDate,
                                  RequestStatus status, UUID requesterId, UUID decidedBy,
                                  Instant decidedAt, String decisionComment,
                                  Instant createdAt, Instant updatedAt) {
        public static RequestResponse of(ApprovalRequest r) {
            return new RequestResponse(r.getId(), r.getType(), r.getTitle(), r.getDescription(),
                    r.getAmount(), r.getStartDate(), r.getEndDate(), r.getStatus(), r.getRequesterId(),
                    r.getDecidedBy(), r.getDecidedAt(), r.getDecisionComment(),
                    r.getCreatedAt(), r.getUpdatedAt());
        }
    }

    public record AuditLogResponse(UUID id, UUID requestId, UUID actorId, String actorEmail,
                                   RequestStatus fromStatus, RequestStatus toStatus,
                                   String comment, Instant createdAt) {
        public static AuditLogResponse of(AuditLog a) {
            return new AuditLogResponse(a.getId(), a.getRequestId(), a.getActorId(), a.getActorEmail(),
                    a.getFromStatus(), a.getToStatus(), a.getComment(), a.getCreatedAt());
        }
    }

    public record PageResponse<T>(java.util.List<T> items, int page, int size, long totalItems, int totalPages) {
        public static <S, T> PageResponse<T> of(org.springframework.data.domain.Page<S> p,
                                                java.util.function.Function<S, T> mapper) {
            return new PageResponse<>(p.getContent().stream().map(mapper).toList(),
                    p.getNumber(), p.getSize(), p.getTotalElements(), p.getTotalPages());
        }
    }
}
