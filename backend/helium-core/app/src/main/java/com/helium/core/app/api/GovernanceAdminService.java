package com.helium.core.app.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.admin.application.AdminSecurityService;
import com.helium.core.admin.application.GovernanceApprovalService;
import com.helium.core.admin.domain.ApprovalRequest;
import com.helium.core.authuser.application.AuthorizationPort;
import com.helium.core.authuser.domain.Role;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * REST-facing maker/checker flow over {@link GovernanceApprovalService}: an admin (the maker) files a
 * request, and a different user holding the request's checker role approves or rejects it. Approval
 * runs the request type's handler (for example FEE_SCHEDULE_UPDATE) in the same transaction.
 */
@Service
public class GovernanceAdminService {
    private final AdminSecurityService securityService;
    private final AuthorizationPort authorizationPort;
    private final GovernanceApprovalService approvalService;
    private final ObjectMapper objectMapper;

    public GovernanceAdminService(
        AdminSecurityService securityService,
        AuthorizationPort authorizationPort,
        GovernanceApprovalService approvalService,
        ObjectMapper objectMapper
    ) {
        this.securityService = securityService;
        this.authorizationPort = authorizationPort;
        this.approvalService = approvalService;
        this.objectMapper = objectMapper;
    }

    public List<ApprovalDto> list(String status) {
        securityService.requireAdminActor();
        ApprovalRequest.Status filter = status == null || status.isBlank()
            ? null
            : parse(ApprovalRequest.Status.class, status, "status");
        return approvalService.list(filter).stream().map(this::toDto).toList();
    }

    public ApprovalDto get(UUID requestId) {
        securityService.requireAdminActor();
        return toDto(approvalService.find(requestId));
    }

    public ApprovalDto create(String requestType, String checkerRole, JsonNode payload) {
        String makerId = securityService.requireAdminActor();
        String type = requestType == null ? "" : requestType.trim().toUpperCase(Locale.ROOT);
        if (!approvalService.supportedRequestTypes().contains(type)) {
            throw new IllegalArgumentException(
                "requestType must be one of " + approvalService.supportedRequestTypes()
            );
        }
        Role checker = checkerRole == null || checkerRole.isBlank() ? Role.ADMIN : parse(Role.class, checkerRole, "checkerRole");
        if (checker == Role.USER) {
            throw new IllegalArgumentException("checkerRole must be a staff role");
        }
        if (payload == null || !payload.isObject()) {
            throw new IllegalArgumentException("payload must be a JSON object");
        }
        return toDto(approvalService.initiateApproval(type, makerId, checker, payload.toString()));
    }

    public ApprovalDto approve(UUID requestId) {
        String checkerId = securityService.requireAdminActor();
        ApprovalRequest request = approvalService.find(requestId);
        requireChecker(request, checkerId, "approve");
        return toDto(approvalService.approveRequest(requestId, checkerId, request.checkerRole()));
    }

    public ApprovalDto reject(UUID requestId) {
        String checkerId = securityService.requireAdminActor();
        ApprovalRequest request = approvalService.find(requestId);
        requireChecker(request, checkerId, "reject");
        return toDto(approvalService.rejectRequest(requestId, checkerId, request.checkerRole()));
    }

    private void requireChecker(ApprovalRequest request, String checkerId, String action) {
        if (request.makerId().equals(checkerId)) {
            throw new ApiForbiddenException("the maker of a request cannot " + action + " it; another admin must");
        }
        if (!authorizationPort.hasRole(UUID.fromString(checkerId), request.checkerRole())) {
            throw new ApiForbiddenException("only a holder of " + request.checkerRole() + " can " + action + " this request");
        }
    }

    private ApprovalDto toDto(ApprovalRequest request) {
        return new ApprovalDto(
            request.id(),
            request.requestType(),
            request.status().name(),
            request.makerId(),
            request.checkerRole().name(),
            request.checkerId(),
            readPayload(request.payloadJson()),
            request.createdAt(),
            request.resolvedAt()
        );
    }

    private JsonNode readPayload(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException exception) {
            return objectMapper.getNodeFactory().textNode(json);
        }
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String field) {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(field + " is not valid: " + value);
        }
    }

    public record ApprovalDto(
        UUID id,
        String requestType,
        String status,
        String makerId,
        String checkerRole,
        String checkerId,
        JsonNode payload,
        Instant createdAt,
        Instant resolvedAt
    ) {}
}
