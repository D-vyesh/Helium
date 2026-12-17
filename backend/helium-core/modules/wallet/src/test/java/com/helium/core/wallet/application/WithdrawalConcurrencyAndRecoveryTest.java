package com.helium.core.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.ledger.application.LedgerAccountView;
import com.helium.core.ledger.application.LedgerPostingCommand;
import com.helium.core.ledger.application.LedgerPostingPort;
import com.helium.core.ledger.application.LedgerPostingResult;
import com.helium.core.ledger.domain.BalanceType;
import com.helium.core.ledger.domain.LedgerAccountOwnerType;
import com.helium.core.ledger.domain.PostingDirection;
import com.helium.core.wallet.domain.BtcUtxoLock;
import com.helium.core.wallet.domain.EthNonceLease;
import com.helium.core.wallet.domain.SolDurableNonce;
import com.helium.core.wallet.domain.UnsignedTransaction;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.Withdrawal;
import com.helium.core.wallet.domain.WithdrawalQueueItem;
import com.helium.core.wallet.domain.WithdrawalQueueStatus;
import com.helium.core.wallet.domain.WithdrawalStatus;
import com.helium.core.wallet.infrastructure.BtcUtxoLockRepository;
import com.helium.core.wallet.infrastructure.EthNonceLeaseRepository;
import com.helium.core.wallet.infrastructure.SignedTransactionRepository;
import com.helium.core.wallet.infrastructure.SolDurableNonceRepository;
import com.helium.core.wallet.infrastructure.UnsignedTransactionRepository;
import com.helium.core.wallet.infrastructure.WithdrawalQueueRepository;
import com.helium.core.wallet.infrastructure.WithdrawalRepository;
import com.helium.core.wallet.infrastructure.blockchain.BitcoinRpcClient;
import com.helium.core.wallet.infrastructure.rpc.CircuitBreakerClient;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class WithdrawalConcurrencyAndRecoveryTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void ethereumNonceAllocatorUsesPgAdvisoryLockAndTakesMaxOfOnChainAndDbLeases() {
        EthNonceLeaseRepository leaseRepo = mock(EthNonceLeaseRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        EthereumNonceAllocator allocator = new EthereumNonceAllocator(leaseRepo, jdbc, clock);

        String source = "0x52908400098527886E0F7030069857D2E4169EE7";
        UUID withdrawalId = UUID.randomUUID();
        when(leaseRepo.findMaxActiveNonce(source.toLowerCase(), 1L)).thenReturn(Optional.of(14L));
        when(leaseRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        BigInteger allocated = allocator.allocateWithdrawalNonce(source, 1L, withdrawalId, BigInteger.valueOf(12L));

        assertThat(allocated).isEqualTo(BigInteger.valueOf(15L));
        verify(jdbc).queryForList(anyString(), eq(source.toLowerCase()), eq(1));
        ArgumentCaptor<EthNonceLease> saved = ArgumentCaptor.forClass(EthNonceLease.class);
        verify(leaseRepo).save(saved.capture());
        assertThat(saved.getValue().nonce()).isEqualTo(15L);
        assertThat(saved.getValue().status()).isEqualTo("LEASED");

        UUID sweepId = UUID.randomUUID();
        BigInteger sweepNonce = allocator.allocateSweepNonce(source, 1L, sweepId, BigInteger.valueOf(10L));
        assertThat(sweepNonce).isEqualTo(BigInteger.valueOf(15L));
    }

    @Test
    void bitcoinRpcClientConvertsBtcPerKvbToSatPerVbyteAndEnablesLockUnspents() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        AtomicReference<String> requestPath = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestPath.set(exchange.getRequestURI().getPath());
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] resp = "{\"result\":{\"psbt\":\"cHNidP8BAHECAAAAAQ==\",\"fee\":0.00003525,\"changepos\":1},\"error\":null}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        try {
            CircuitBreakerClient cb = mock(CircuitBreakerClient.class);
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            when(cb.executeWithFailover(eq("BTC"), any())).thenAnswer(inv -> {
                CircuitBreakerClient.RpcCall<?> call = inv.getArgument(1);
                return call.execute(baseUrl);
            });
            BitcoinRpcClient client = new BitcoinRpcClient(cb, mapper, "helium-hot");

            // 0.00025 BTC/kvB = 25,000 sat / 1,000 vB = 25.000 sat/vB
            var funded = client.createFundedPsbt("bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh", new BigDecimal("0.01"), new BigDecimal("0.00025"), 850_000L);

            assertThat(funded.psbt()).isEqualTo("cHNidP8BAHECAAAAAQ==");
            assertThat(requestPath.get()).isEqualTo("/wallet/helium-hot");
            JsonNode rpcJson = mapper.readTree(requestBody.get());
            JsonNode options = rpcJson.path("params").path(3);
            assertThat(options.path("lockUnspents").asBoolean()).isTrue();
            assertThat(options.path("replaceable").asBoolean()).isTrue();
            assertThat(options.path("fee_rate").decimalValue()).isEqualByComparingTo("25.000");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void failureRecoveryRefundsLockedBalanceReleasesAllChainLocksAndMarksWithdrawalFailed() {
        WithdrawalRepository withdrawalRepo = mock(WithdrawalRepository.class);
        WithdrawalQueueRepository queueRepo = mock(WithdrawalQueueRepository.class);
        UnsignedTransactionRepository unsignedRepo = mock(UnsignedTransactionRepository.class);
        SignedTransactionRepository signedRepo = mock(SignedTransactionRepository.class);
        BtcUtxoLockRepository utxoRepo = mock(BtcUtxoLockRepository.class);
        EthNonceLeaseRepository nonceRepo = mock(EthNonceLeaseRepository.class);
        SolDurableNonceRepository solNonceRepo = mock(SolDurableNonceRepository.class);
        WalletLedgerAccounts ledgerAccounts = mock(WalletLedgerAccounts.class);
        LedgerPostingPort postingPort = mock(LedgerPostingPort.class);
        WalletAuditService auditService = mock(WalletAuditService.class);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        WithdrawalFailureRecoveryService recovery = new WithdrawalFailureRecoveryService(
            withdrawalRepo, queueRepo, unsignedRepo, signedRepo, utxoRepo, nonceRepo, solNonceRepo,
            ledgerAccounts, postingPort, auditService, clock
        );

        UUID userId = UUID.randomUUID();
        Withdrawal withdrawal = Withdrawal.request(
            "req-1", "a".repeat(64), userId, "ETH", "ETH",
            "0x52908400098527886E0F7030069857D2E4169EE7", null,
            new BigDecimal("1.0"), new BigDecimal("0.01"), UUID.randomUUID(), NOW.minusSeconds(60)
        );
        withdrawal.approve("admin-1", NOW.minusSeconds(30));
        WithdrawalQueueItem queueItem = WithdrawalQueueItem.enqueue(withdrawal.id(), NOW.minusSeconds(60));
        BtcUtxoLock btcLock = BtcUtxoLock.lockForWithdrawal("BTC", "txid-1", 0, 50_000L, withdrawal.id(), NOW.minusSeconds(30));
        EthNonceLease nonceLease = EthNonceLease.leaseForWithdrawal("0x1111111111111111111111111111111111111111", 1L, 9L, withdrawal.id(), NOW.minusSeconds(30), NOW.plusSeconds(1800));
        SolDurableNonce solNonce = SolDurableNonce.register("SOL", "NonceAccount11111111111111111111111111111", "Authority1111111111111111111111111111111", "hash-1", NOW.minusSeconds(60));
        solNonce.claim(withdrawal.id(), "hash-1", NOW.minusSeconds(30));
        UnsignedTransaction unsignedTx = UnsignedTransaction.built(
            withdrawal.id(), "ETH", "ETH", "EIP1559_JSON", "eth-eip1559-v2", "{}", null, 9L, null, BigDecimal.ZERO, "{}", NOW.minusSeconds(20)
        );

        UUID lockedAccountId = UUID.randomUUID();
        UUID availableAccountId = UUID.randomUUID();
        UUID refundTxId = UUID.randomUUID();

        when(withdrawalRepo.findByIdForUpdate(withdrawal.id())).thenReturn(Optional.of(withdrawal));
        when(queueRepo.findByWithdrawalIdForUpdate(withdrawal.id())).thenReturn(Optional.of(queueItem));
        when(ledgerAccounts.userLocked(userId.toString(), "ETH")).thenReturn(
            new LedgerAccountView(lockedAccountId, LedgerAccountOwnerType.USER, userId.toString(), "ETH", BalanceType.LOCKED)
        );
        when(ledgerAccounts.userAvailable(userId.toString(), "ETH")).thenReturn(
            new LedgerAccountView(availableAccountId, LedgerAccountOwnerType.USER, userId.toString(), "ETH", BalanceType.AVAILABLE)
        );
        when(postingPort.post(any())).thenReturn(new LedgerPostingResult(refundTxId, "k", false));
        when(utxoRepo.findAllByLockedByWithdrawalIdAndReleasedAtIsNull(withdrawal.id())).thenReturn(List.of(btcLock));
        when(nonceRepo.findAllByWithdrawalId(withdrawal.id())).thenReturn(List.of(nonceLease));
        when(solNonceRepo.findAllByLockedByWithdrawalId(withdrawal.id())).thenReturn(List.of(solNonce));
        when(unsignedRepo.findByWithdrawalIdAndActiveTrue(withdrawal.id())).thenReturn(Optional.of(unsignedTx));
        when(signedRepo.findByWithdrawalIdAndActiveTrue(withdrawal.id())).thenReturn(Optional.empty());

        recovery.failAndRefund(withdrawal.id(), "system-recovery", "Execution reverted on-chain");

        assertThat(withdrawal.status()).isEqualTo(WithdrawalStatus.FAILED);
        assertThat(queueItem.status()).isEqualTo(WithdrawalQueueStatus.FAILED);
        assertThat(btcLock.releasedAt()).isEqualTo(NOW);
        assertThat(nonceLease.status()).isEqualTo("RELEASED");
        assertThat(solNonce.lockedByWithdrawalId()).isNull();
        assertThat(unsignedTx.active()).isFalse();

        ArgumentCaptor<LedgerPostingCommand> cmdCaptor = ArgumentCaptor.forClass(LedgerPostingCommand.class);
        verify(postingPort).post(cmdCaptor.capture());
        assertThat(cmdCaptor.getValue().lines()).anySatisfy(line -> {
            assertThat(line.accountId()).isEqualTo(lockedAccountId);
            assertThat(line.direction()).isEqualTo(PostingDirection.DEBIT);
            assertThat(line.amount()).isEqualByComparingTo("1.01");
        });
        assertThat(cmdCaptor.getValue().lines()).anySatisfy(line -> {
            assertThat(line.accountId()).isEqualTo(availableAccountId);
            assertThat(line.direction()).isEqualTo(PostingDirection.CREDIT);
            assertThat(line.amount()).isEqualByComparingTo("1.01");
        });
        verify(auditService).record(WalletAuditEventType.WITHDRAWAL_FAILED_REFUNDED, withdrawal.id(), "system-recovery", "Execution reverted on-chain");
    }
}
