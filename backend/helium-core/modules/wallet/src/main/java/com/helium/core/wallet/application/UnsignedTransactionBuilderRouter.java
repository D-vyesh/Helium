package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.Asset;
import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class UnsignedTransactionBuilderRouter {
    private final Map<String, UnsignedTransactionBuilder> builders;
    private final BlockchainNetworkRepository networkRepository;

    public UnsignedTransactionBuilderRouter(List<UnsignedTransactionBuilder> builders) {
        this(builders, null);
    }

    @Autowired
    public UnsignedTransactionBuilderRouter(
        List<UnsignedTransactionBuilder> builders,
        BlockchainNetworkRepository networkRepository
    ) {
        this.builders = builders.stream().collect(Collectors.toUnmodifiableMap(
            builder -> Asset.normalizeCode(builder.assetCode()),
            Function.identity(),
            (left, right) -> { throw new IllegalStateException("duplicate unsigned transaction builder"); }
        ));
        this.networkRepository = networkRepository;
    }

    public UnsignedTransactionBuilder requiredBuilder(String assetOrNetworkCode) {
        String key = BlockchainNetwork.normalizeNetworkCode(assetOrNetworkCode);
        UnsignedTransactionBuilder direct = builders.get(key);
        if (direct != null) {
            return direct;
        }
        if (networkRepository != null) {
            String family = networkRepository.findById(key).map(BlockchainNetwork::networkFamily).orElse(null);
            if (family != null && builders.containsKey(family)) {
                return builders.get(family);
            }
        }
        if ("USDT_ERC20".equals(key)) {
            UnsignedTransactionBuilder eth = builders.get("ETH");
            if (eth != null) {
                return eth;
            }
        }
        if ("USDT_SPL".equals(key)) {
            UnsignedTransactionBuilder sol = builders.get("SOL");
            if (sol != null) {
                return sol;
            }
        }
        throw new WalletValidationException("no unsigned transaction builder is configured for " + key);
    }
}
