package com.helium.core.app.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.admin.application.AdminSecurityService;
import com.helium.core.admin.application.GovernanceApprovalService;
import com.helium.core.admin.domain.ApprovalRequest;
import com.helium.core.authuser.application.AuthorizationPort;
import com.helium.core.authuser.domain.Role;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GovernanceAdminServiceTest {
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final UUID maker = UUID.randomUUID();
    private final UUID checker = UUID.randomUUID();
    private AdminSecurityService securityService;
    private AuthorizationPort authorizationPort;
    private GovernanceApprovalService approvalService;
    private GovernanceAdminService service;

    @BeforeEach
    void setUp() {
        securityService = mock(AdminSecurityService.class);
        authorizationPort = mock(AuthorizationPort.class);
        approvalService = mock(GovernanceApprovalService.class);
        when(approvalService.supportedRequestTypes()).thenReturn(Set.of("FEE_SCHEDULE_UPDATE", "MARKET_LISTING"));
        when(approvalService.initiateApproval(anyString(), anyString(), any(), anyString())).thenAnswer(invocation ->
            new ApprovalRequest(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2), invocation.getArgument(3))
        );
        service = new GovernanceAdminService(securityService, authorizationPort, approvalService, objectMapper);
    }

    @Test
    void makerFilesARequestWithTheirOwnIdAndADefaultAdminChecker() throws Exception {
        when(securityService.requireAdminActor()).thenReturn(maker.toString());

        GovernanceAdminService.ApprovalDto created = service.create(
            "fee_schedule_update", null, objectMapper.readTree("{\"marketSymbol\":\"BTC-USDT\"}")
        );

        assertThat(created.status()).isEqualTo("PENDING");
        assertThat(created.makerId()).isEqualTo(maker.toString());
        assertThat(created.checkerRole()).isEqualTo("ADMIN");
        assertThat(created.payload().path("marketSymbol").asText()).isEqualTo("BTC-USDT");
    }

    @Test
    void unknownRequestTypeIsRefused() throws Exception {
        when(securityService.requireAdminActor()).thenReturn(maker.toString());

        assertThatThrownBy(() -> service.create("DROP_TABLES", null, objectMapper.readTree("{}")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("FEE_SCHEDULE_UPDATE");
    }

    @Test
    void makerCannotApproveTheirOwnRequest() {
        ApprovalRequest request = new ApprovalRequest("FEE_SCHEDULE_UPDATE", maker.toString(), Role.ADMIN, "{}");
        when(approvalService.find(request.id())).thenReturn(request);
        when(securityService.requireAdminActor()).thenReturn(maker.toString());
        when(authorizationPort.hasRole(maker, Role.ADMIN)).thenReturn(true);

        assertThatThrownBy(() -> service.approve(request.id()))
            .isInstanceOf(ApiForbiddenException.class)
            .hasMessageContaining("maker");
        verify(approvalService, never()).approveRequest(any(), any(), any());
    }

    @Test
    void checkerMustHoldTheRequestsCheckerRole() {
        ApprovalRequest request = new ApprovalRequest("FEE_SCHEDULE_UPDATE", maker.toString(), Role.TREASURY_ADMIN, "{}");
        when(approvalService.find(request.id())).thenReturn(request);
        when(securityService.requireAdminActor()).thenReturn(checker.toString());

        assertThatThrownBy(() -> service.approve(request.id()))
            .isInstanceOf(ApiForbiddenException.class)
            .hasMessageContaining("TREASURY_ADMIN");
    }

    @Test
    void anotherAdminWithTheRoleApproves() {
        ApprovalRequest request = new ApprovalRequest("FEE_SCHEDULE_UPDATE", maker.toString(), Role.ADMIN, "{}");
        when(approvalService.find(request.id())).thenReturn(request);
        when(securityService.requireAdminActor()).thenReturn(checker.toString());
        when(authorizationPort.hasRole(checker, Role.ADMIN)).thenReturn(true);
        when(approvalService.approveRequest(request.id(), checker.toString(), Role.ADMIN)).thenAnswer(invocation -> {
            request.approve(checker.toString());
            return request;
        });

        GovernanceAdminService.ApprovalDto approved = service.approve(request.id());

        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.checkerId()).isEqualTo(checker.toString());
        verify(approvalService).approveRequest(eq(request.id()), eq(checker.toString()), eq(Role.ADMIN));
    }

    @Test
    void listFiltersByStatus() {
        when(securityService.requireAdminActor()).thenReturn(checker.toString());

        service.list("pending");

        verify(approvalService).list(ApprovalRequest.Status.PENDING);
    }
}
