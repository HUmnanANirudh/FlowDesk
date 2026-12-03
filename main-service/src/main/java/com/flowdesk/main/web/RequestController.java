package com.flowdesk.main.web;

import com.flowdesk.main.domain.RequestStatus;
import com.flowdesk.main.security.CurrentUser;
import com.flowdesk.main.service.RequestService;
import com.flowdesk.main.web.Dtos.AuditLogResponse;
import com.flowdesk.main.web.Dtos.CreateRequestBody;
import com.flowdesk.main.web.Dtos.DecisionBody;
import com.flowdesk.main.web.Dtos.PageResponse;
import com.flowdesk.main.web.Dtos.RequestResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/requests")
@Tag(name = "Requests")
@SecurityRequirement(name = "bearer")
public class RequestController {

    private final RequestService requests;

    public RequestController(RequestService requests) {
        this.requests = requests;
    }

    @Operation(summary = "Submit a leave or expense request (status starts as SUBMITTED)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RequestResponse submit(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateRequestBody body) {
        var in = new RequestService.NewRequest(body.type(), body.title(), body.description(),
                body.amount(), body.startDate(), body.endDate());
        return RequestResponse.of(requests.submit(CurrentUser.from(jwt), in));
    }

    @Operation(summary = "List requests. Employees see their own; managers/admins see the whole tenant")
    @GetMapping
    public PageResponse<RequestResponse> list(@AuthenticationPrincipal Jwt jwt,
                                              @RequestParam(required = false) RequestStatus status,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        var pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        return PageResponse.of(requests.list(CurrentUser.from(jwt), status, pageable), RequestResponse::of);
    }

    @Operation(summary = "Get one request")
    @GetMapping("/{id}")
    public RequestResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return RequestResponse.of(requests.get(CurrentUser.from(jwt), id));
    }

    @Operation(summary = "Approve a SUBMITTED request (manager/admin; not your own)")
    @PostMapping("/{id}/approve")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public RequestResponse approve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                   @Valid @RequestBody(required = false) DecisionBody body) {
        return RequestResponse.of(requests.decide(CurrentUser.from(jwt), id, RequestStatus.APPROVED,
                body == null ? null : body.comment()));
    }

    @Operation(summary = "Reject a SUBMITTED request; a comment is required (manager/admin; not your own)")
    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    public RequestResponse reject(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                  @Valid @RequestBody(required = false) DecisionBody body) {
        return RequestResponse.of(requests.decide(CurrentUser.from(jwt), id, RequestStatus.REJECTED,
                body == null ? null : body.comment()));
    }

    @Operation(summary = "Audit trail (every status change) of one request, oldest first")
    @GetMapping("/{id}/audit")
    public List<AuditLogResponse> audit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return requests.auditTrail(CurrentUser.from(jwt), id).stream().map(AuditLogResponse::of).toList();
    }
}
