package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.DepositAddressPoolEntry;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.infrastructure.DepositAddressPoolRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bitcoinj.core.Base58;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SolAddressPoolService {
    private final DepositAddressPoolRepository poolRepository;
    private final Clock clock;

    public SolAddressPoolService(DepositAddressPoolRepository poolRepository, Clock clock) {
        this.poolRepository = poolRepository;
        this.clock = clock;
    }

    @Transactional
    public DepositAddressAllocation allocateAddress(UUID userId, String networkCode) {
        String normalizedNetwork = BlockchainNetwork.normalizeNetworkCode(networkCode);
        DepositAddressPoolEntry entry = poolRepository.claimNextAvailable(normalizedNetwork)
            .or(() -> "USDT_SPL".equals(normalizedNetwork)
                ? poolRepository.claimNextAvailable("SOL")
                : java.util.Optional.empty())
            .orElseThrow(() -> new IllegalStateException(
                "No pre-provisioned Ed25519 deposit addresses available in wallet_deposit_address_pool for " + normalizedNetwork
            ));
        entry.allocateTo(userId, clock.instant());
        poolRepository.save(entry);
        return new DepositAddressAllocation(
            entry.address(),
            entry.derivationIndex(),
            entry.keyAlias(),
            entry.custodyProvider()
        );
    }

    @Transactional
    public int importPoolEntries(String networkCode, String custodyProvider, List<PoolEntrySeed> entries) {
        String normalizedNetwork = BlockchainNetwork.normalizeNetworkCode(networkCode);
        String provider = BlockchainNetwork.requireText(custodyProvider, "custodyProvider", 80);
        if (entries == null || entries.isEmpty()) {
            throw new WalletValidationException("at least one pool address is required");
        }
        List<DepositAddressPoolEntry> toSave = new ArrayList<>();
        for (PoolEntrySeed seed : entries) {
            validateSolanaPublicKey(seed.address());
            if (poolRepository.findByNetworkCodeAndAddress(normalizedNetwork, seed.address().trim()).isPresent()) {
                continue;
            }
            toSave.add(DepositAddressPoolEntry.create(
                normalizedNetwork,
                seed.address().trim(),
                seed.keyAlias(),
                seed.keyVersion(),
                provider,
                seed.derivationIndex(),
                clock.instant()
            ));
        }
        poolRepository.saveAll(toSave);
        return toSave.size();
    }

    public long availableCount(String networkCode) {
        return poolRepository.countByNetworkCodeAndAllocatedUserIdIsNull(BlockchainNetwork.normalizeNetworkCode(networkCode));
    }

    public static void validateSolanaPublicKey(String address) {
        String trimmed = BlockchainNetwork.requireText(address, "address", 160);
        try {
            byte[] decoded = Base58.decode(trimmed);
            if (decoded.length != 32) {
                throw new WalletValidationException("Solana Ed25519 address must decode to 32 bytes");
            }
        } catch (WalletValidationException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new WalletValidationException("Invalid Solana Base58 address: " + ex.getMessage());
        }
    }

    public record DepositAddressAllocation(
        String address,
        Integer derivationIndex,
        String keyAlias,
        String custodyProvider
    ) {}

    public record PoolEntrySeed(
        String address,
        String keyAlias,
        String keyVersion,
        Integer derivationIndex
    ) {}
}
