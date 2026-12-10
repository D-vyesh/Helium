package com.helium.core.wallet.api;

import com.helium.core.wallet.application.BlockchainHealthAdminView;
import com.helium.core.wallet.application.BlockchainProviderAdminService;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.CustodyKeyStatus;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.WithdrawalStatus;
import com.helium.core.wallet.infrastructure.CustodyKeyRepository;
import com.helium.core.wallet.infrastructure.ReconciliationDiscrepancyRepository;
import com.helium.core.wallet.infrastructure.WithdrawalQueueRepository;
import com.helium.core.wallet.infrastructure.WithdrawalRepository;
import com.helium.core.wallet.infrastructure.rpc.RpcProviderHealthState;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/exchange-operations")
public class ExchangeOperationsController {
    private final BlockchainProviderAdminService providerAdminService;
    private final CustodyKeyRepository custodyKeyRepository;
    private final WithdrawalRepository withdrawalRepository;
    private final ReconciliationDiscrepancyRepository discrepancyRepository;
    private final JdbcTemplate jdbcTemplate;

    public ExchangeOperationsController(BlockchainProviderAdminService providerAdminService) {
        this(providerAdminService, null, null, null, null);
    }

    @Autowired
    public ExchangeOperationsController(
        BlockchainProviderAdminService providerAdminService,
        CustodyKeyRepository custodyKeyRepository,
        WithdrawalRepository withdrawalRepository,
        ReconciliationDiscrepancyRepository discrepancyRepository,
        JdbcTemplate jdbcTemplate
    ) {
        this.providerAdminService = providerAdminService;
        this.custodyKeyRepository = custodyKeyRepository;
        this.withdrawalRepository = withdrawalRepository;
        this.discrepancyRepository = discrepancyRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/health/rpc-nodes")
    public ResponseEntity<Map<String, Object>> getRpcHealth() {
        BlockchainHealthAdminView health = providerAdminService.health();
        Map<String, Object> body = Map.of(
            "status", health.overallState().name(),
            "healthyProviders", health.healthyProviders(),
            "degradedProviders", health.degradedProviders(),
            "unavailableProviders", health.unavailableProviders(),
            "providers", health.providers()
        );
        return health.overallState() == RpcProviderHealthState.UNAVAILABLE
            ? ResponseEntity.status(503).body(body)
            : ResponseEntity.ok(body);
    }

    @GetMapping("/custody/dashboard")
    public ResponseEntity<Map<String, Object>> getCustodyDashboard() {
        long activeKeys = custodyKeyRepository == null
            ? 0L
            : custodyKeyRepository.findAll().stream().filter(k -> k.status() == CustodyKeyStatus.ACTIVE).count();
        long offlineQueue = jdbcTemplate == null
            ? 0L
            : queryCount("select count(*) from wallet_withdrawal_queue where status = 'AWAITING_OFFLINE_SIGNATURE'");
        long pendingWithdrawals = withdrawalRepository == null
            ? 0L
            : withdrawalRepository.countByStatusIn(List.of(WithdrawalStatus.REQUESTED, WithdrawalStatus.APPROVED, WithdrawalStatus.BROADCASTED));
        long openDiscrepancies = discrepancyRepository == null ? 0L : discrepancyRepository.count();
        String hotWalletHealth = activeKeys >= 1 && openDiscrepancies == 0 ? "HEALTHY" : "ATTENTION_REQUIRED";
        return ResponseEntity.ok(Map.of(
            "hotWalletHealth", hotWalletHealth,
            "activeCustodyKeys", activeKeys,
            "coldWalletQueueSize", offlineQueue,
            "totalPendingWithdrawals", pendingWithdrawals,
            "reconciliationDiscrepancies", openDiscrepancies
        ));
    }

    @GetMapping("/custody/risk")
    public ResponseEntity<Map<String, Object>> getRiskDashboard() {
        long sanctionsHits = jdbcTemplate == null
            ? 0L
            : queryCount("select count(*) from wallet_audit_events where event_type in ('WITHDRAWAL_SANCTIONS_BLOCKED', 'DEPOSIT_SANCTIONS_BLOCKED')");
        long reviewRequiredDeposits = jdbcTemplate == null
            ? 0L
            : queryCount("select count(*) from wallet_deposits where status = 'CHAIN_REVIEW_REQUIRED'");
        long frozenAccounts = jdbcTemplate == null
            ? 0L
            : queryCount("select count(*) from auth_user_accounts where status = 'FROZEN'");
        return ResponseEntity.ok(Map.of(
            "activeVelocityFlags", reviewRequiredDeposits,
            "activeSanctionsFlags", sanctionsHits,
            "frozenAccounts", frozenAccounts
        ));
    }

    private long queryCount(String sql) {
        Long count = jdbcTemplate.queryForObject(sql, Long.class);
        return count == null ? 0L : count;
    }
}
