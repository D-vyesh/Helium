package com.helium.core.app.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Admin governance approvals (maker/checker) and manual market halt/resume. */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Admin")
public class AdminControlApiController {
    private final GovernanceAdminService governanceAdminService;
    private final MarketHaltAdminService marketHaltAdminService;

    public AdminControlApiController(GovernanceAdminService governanceAdminService, MarketHaltAdminService marketHaltAdminService) {
        this.governanceAdminService = governanceAdminService;
        this.marketHaltAdminService = marketHaltAdminService;
    }

    /** Latest 200 requests; {@code status} = PENDING, APPROVED or REJECTED filters them. */
    @GetMapping("/governance/approvals")
    public List<GovernanceAdminService.ApprovalDto> approvals(@RequestParam(required = false) String status) {
        return governanceAdminService.list(status);
    }

    @GetMapping("/governance/approvals/{requestId}")
    public GovernanceAdminService.ApprovalDto approval(@PathVariable UUID requestId) {
        return governanceAdminService.get(requestId);
    }

    @PostMapping("/governance/approvals")
    @ResponseStatus(HttpStatus.CREATED)
    public GovernanceAdminService.ApprovalDto createApproval(@Valid @RequestBody ApprovalCreateRequest request) {
        return governanceAdminService.create(request.requestType(), request.checkerRole(), request.payload());
    }

    @PostMapping("/governance/approvals/{requestId}/approve")
    public GovernanceAdminService.ApprovalDto approve(@PathVariable UUID requestId) {
        return governanceAdminService.approve(requestId);
    }

    @PostMapping("/governance/approvals/{requestId}/reject")
    public GovernanceAdminService.ApprovalDto reject(@PathVariable UUID requestId) {
        return governanceAdminService.reject(requestId);
    }

    @GetMapping("/markets/{symbol}/trading-status")
    public MarketHaltAdminService.MarketHaltStatus marketStatus(@PathVariable String symbol) {
        return marketHaltAdminService.status(symbol);
    }

    @PostMapping("/markets/{symbol}/halt")
    public MarketHaltAdminService.MarketHaltStatus haltMarket(
        @PathVariable String symbol,
        @Valid @RequestBody MarketControlRequest request
    ) {
        return marketHaltAdminService.halt(symbol, request.reason());
    }

    @PostMapping("/markets/{symbol}/resume")
    public MarketHaltAdminService.MarketHaltStatus resumeMarket(
        @PathVariable String symbol,
        @Valid @RequestBody MarketControlRequest request
    ) {
        return marketHaltAdminService.resume(symbol, request.reason());
    }

    public record ApprovalCreateRequest(
        @NotBlank @Size(max = 60) String requestType,
        @Size(max = 60) String checkerRole,
        @NotNull JsonNode payload
    ) {}

    public record MarketControlRequest(@NotBlank @Size(max = 500) String reason) {}
}
