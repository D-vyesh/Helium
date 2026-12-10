package com.helium.core.wallet.infrastructure.blockchain;

import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Registry holding all active blockchain providers, resolving token networks by network family.
 */
@Component
public class BlockchainProviderRegistry {

    private final Map<String, BlockchainProvider> providers;
    private final BlockchainNetworkRepository networkRepository;

    public BlockchainProviderRegistry(List<BlockchainProvider> providerList) {
        this(providerList, null);
    }

    @Autowired
    public BlockchainProviderRegistry(
        List<BlockchainProvider> providerList,
        BlockchainNetworkRepository networkRepository
    ) {
        this.providers = providerList.stream()
            .collect(Collectors.toMap(BlockchainProvider::networkId, Function.identity()));
        this.networkRepository = networkRepository;
    }

    public Optional<BlockchainProvider> getProvider(String networkId) {
        if (networkId == null || networkId.isBlank()) {
            return Optional.empty();
        }
        String normalized = BlockchainNetwork.normalizeNetworkCode(networkId);
        BlockchainProvider direct = providers.get(normalized);
        if (direct != null) {
            return Optional.of(direct);
        }
        if (networkRepository != null) {
            Optional<BlockchainNetwork> network = networkRepository.findById(normalized);
            if (network.isPresent()) {
                return Optional.ofNullable(providers.get(network.get().networkFamily()));
            }
        }
        if ("USDT_ERC20".equals(normalized) || normalized.startsWith("ETH")) {
            return Optional.ofNullable(providers.get("ETH"));
        }
        if ("USDT_SPL".equals(normalized) || normalized.startsWith("SOL")) {
            return Optional.ofNullable(providers.get("SOL"));
        }
        if (normalized.startsWith("BTC")) {
            return Optional.ofNullable(providers.get("BTC"));
        }
        return Optional.empty();
    }

    public BlockchainProvider getRequiredProvider(String networkId) {
        return getProvider(networkId)
            .orElseThrow(() -> new IllegalArgumentException("No blockchain provider found for network: " + networkId));
    }
}
