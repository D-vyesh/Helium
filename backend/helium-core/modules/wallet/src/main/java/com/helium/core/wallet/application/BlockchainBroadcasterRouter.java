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
public class BlockchainBroadcasterRouter {
    private final Map<String, BlockchainBroadcastService> broadcasters;
    private final BlockchainNetworkRepository networkRepository;

    public BlockchainBroadcasterRouter(List<BlockchainBroadcastService> broadcasters) {
        this(broadcasters, null);
    }

    @Autowired
    public BlockchainBroadcasterRouter(
        List<BlockchainBroadcastService> broadcasters,
        BlockchainNetworkRepository networkRepository
    ) {
        this.broadcasters = broadcasters.stream()
            .collect(Collectors.toUnmodifiableMap(
                broadcaster -> Asset.normalizeCode(broadcaster.assetCode()),
                Function.identity()
            ));
        this.networkRepository = networkRepository;
    }

    public BlockchainBroadcastService requiredBroadcaster(String assetOrNetworkCode) {
        String key = BlockchainNetwork.normalizeNetworkCode(assetOrNetworkCode);
        BlockchainBroadcastService direct = broadcasters.get(key);
        if (direct != null) {
            return direct;
        }
        if (networkRepository != null) {
            String family = networkRepository.findById(key).map(BlockchainNetwork::networkFamily).orElse(null);
            if (family != null && broadcasters.containsKey(family)) {
                return broadcasters.get(family);
            }
        }
        if ("USDT_ERC20".equals(key)) {
            BlockchainBroadcastService eth = broadcasters.get("ETH");
            if (eth != null) {
                return eth;
            }
        }
        if ("USDT_SPL".equals(key)) {
            BlockchainBroadcastService sol = broadcasters.get("SOL");
            if (sol != null) {
                return sol;
            }
        }
        throw new WalletValidationException("no blockchain broadcaster is configured for " + assetOrNetworkCode);
    }
}
