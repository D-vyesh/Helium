package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.EthNonceLease;
import com.helium.core.wallet.infrastructure.EthNonceLeaseRepository;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Serializes nonce allocation per EVM sender address and chain ID using PostgreSQL advisory locks
 * and durable leases in wallet_eth_nonce_leases, preventing concurrent withdrawal nonce collisions.
 */
@Service
public class EthereumNonceAllocator {
    private static final Duration LEASE_TTL = Duration.ofMinutes(30);

    private final EthNonceLeaseRepository leaseRepository;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public EthereumNonceAllocator(
        EthNonceLeaseRepository leaseRepository,
        JdbcTemplate jdbcTemplate,
        Clock clock
    ) {
        this.leaseRepository = leaseRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    @Transactional
    public BigInteger allocateWithdrawalNonce(
        String sourceAddress,
        long chainId,
        UUID withdrawalId,
        BigInteger onChainPendingNonce
    ) {
        String normalizedAddr = normalizeAddress(sourceAddress);
        long allocated = nextAvailableNonce(normalizedAddr, chainId, onChainPendingNonce);
        Instant now = clock.instant();
        leaseRepository.save(EthNonceLease.leaseForWithdrawal(
            normalizedAddr,
            chainId,
            allocated,
            withdrawalId,
            now,
            now.plus(LEASE_TTL)
        ));
        return BigInteger.valueOf(allocated);
    }

    /** Allocates a collision-free nonce for an EVM gas topup or sweep transaction using the same advisory lock. */
    @Transactional
    public BigInteger allocateSweepNonce(
        String sourceAddress,
        long chainId,
        UUID sweepBatchId,
        BigInteger onChainPendingNonce
    ) {
        String normalizedAddr = normalizeAddress(sourceAddress);
        long allocated = nextAvailableNonce(normalizedAddr, chainId, onChainPendingNonce);
        Instant now = clock.instant();
        leaseRepository.save(EthNonceLease.leaseForSweep(
            normalizedAddr,
            chainId,
            allocated,
            sweepBatchId,
            now,
            now.plus(LEASE_TTL)
        ));
        return BigInteger.valueOf(allocated);
    }

    private long nextAvailableNonce(String normalizedAddr, long chainId, BigInteger onChainPendingNonce) {
        jdbcTemplate.queryForList(
            "select pg_advisory_xact_lock(hashtext('helium-eth-nonce:' || ?), ?)",
            normalizedAddr,
            (int) chainId
        );
        long onChain = onChainPendingNonce == null ? 0L : onChainPendingNonce.longValueExact();
        long dbNext = leaseRepository.findMaxActiveNonce(normalizedAddr, chainId)
            .map(maxNonce -> maxNonce + 1L)
            .orElse(0L);
        return Math.max(onChain, dbNext);
    }

    private static String normalizeAddress(String sourceAddress) {
        return sourceAddress.trim().toLowerCase(Locale.ROOT);
    }
}
