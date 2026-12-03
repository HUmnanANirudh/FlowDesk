package com.flowdesk.main.web;

import com.flowdesk.main.security.CurrentUser;
import com.flowdesk.main.service.RequestService;
import com.flowdesk.main.web.Dtos.AuditLogResponse;
import com.flowdesk.main.web.Dtos.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Audit (admin)")
@SecurityRequirement(name = "bearer")
public class AuditController {

    private final RequestService requests;

    public AuditController(RequestService requests) {
        this.requests = requests;
    }

    @Operation(summary = "Tenant-wide audit log, newest first")
    @GetMapping
    public PageResponse<AuditLogResponse> list(@AuthenticationPrincipal Jwt jwt,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "50") int size) {
        var pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        return PageResponse.of(requests.auditLog(CurrentUser.from(jwt), pageable), AuditLogResponse::of);
    }
}
