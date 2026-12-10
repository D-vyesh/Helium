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
public class TransactionSignatureAssemblerRouter {
    private final Map<String, TransactionSignatureAssembler> assemblers;
    private final BlockchainNetworkRepository networkRepository;

    public TransactionSignatureAssemblerRouter(List<TransactionSignatureAssembler> assemblers) {
        this(assemblers, null);
    }

    @Autowired
    public TransactionSignatureAssemblerRouter(
        List<TransactionSignatureAssembler> assemblers,
        BlockchainNetworkRepository networkRepository
    ) {
        this.assemblers = assemblers.stream().collect(Collectors.toUnmodifiableMap(
            assembler -> Asset.normalizeCode(assembler.assetCode()),
            Function.identity(),
            (left, right) -> { throw new IllegalStateException("duplicate transaction signature assembler"); }
        ));
        this.networkRepository = networkRepository;
    }

    public TransactionSignatureAssembler requiredAssembler(String assetOrNetworkCode) {
        String key = BlockchainNetwork.normalizeNetworkCode(assetOrNetworkCode);
        TransactionSignatureAssembler direct = assemblers.get(key);
        if (direct != null) {
            return direct;
        }
        if (networkRepository != null) {
            String family = networkRepository.findById(key).map(BlockchainNetwork::networkFamily).orElse(null);
            if (family != null && assemblers.containsKey(family)) {
                return assemblers.get(family);
            }
        }
        if ("USDT_ERC20".equals(key)) {
            TransactionSignatureAssembler eth = assemblers.get("ETH");
            if (eth != null) {
                return eth;
            }
        }
        if ("USDT_SPL".equals(key)) {
            TransactionSignatureAssembler sol = assemblers.get("SOL");
            if (sol != null) {
                return sol;
            }
        }
        throw new WalletValidationException("no transaction signature assembler is configured for " + key);
    }
}
