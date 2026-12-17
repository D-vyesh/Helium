package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.HdWalletChain;
import com.helium.core.wallet.domain.SignedTransaction;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.infrastructure.HdWalletChainRepository;
import com.helium.core.wallet.infrastructure.blockchain.BitcoinRpcClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class BitcoinBroadcaster implements BlockchainBroadcastService {
    private final BitcoinRpcClient rpcClient;
    private final HdWalletChainRepository hdWalletChainRepository;
    private final Clock clock;

    public BitcoinBroadcaster(BitcoinRpcClient rpcClient, Clock clock) {
        this(rpcClient, null, clock);
    }

    @Autowired
    public BitcoinBroadcaster(
        BitcoinRpcClient rpcClient,
        HdWalletChainRepository hdWalletChainRepository,
        Clock clock
    ) {
        this.rpcClient = rpcClient;
        this.hdWalletChainRepository = hdWalletChainRepository;
        this.clock = clock;
    }

    @Override
    public String assetCode() {
        return "BTC";
    }

    @Override
    public BroadcastResult broadcast(SignedTransaction tx) {
        if (!"SIGNED_PSBT".equals(tx.format())) {
            throw new WalletValidationException("BTC broadcaster requires a signed PSBT");
        }
        String walletName = hdWalletChainRepository == null
            ? null
            : hdWalletChainRepository.findByNetworkCode("BTC").map(HdWalletChain::watchWalletName).orElse(null);
        Instant start = clock.instant();
        BitcoinRpcClient.FinalizedPsbt finalized = rpcClient.finalizePsbt(walletName, tx.serializedPayload());
        String txHash = rpcClient.sendRawTransaction(walletName, finalized.rawTransactionHex().getBytes(StandardCharsets.US_ASCII));
        Instant now = clock.instant();
        return new BroadcastResult(
            tx.withdrawalId(),
            tx.id(),
            tx.assetCode(),
            tx.networkCode(),
            txHash,
            "BITCOIN_CORE",
            "bitcoin-core-rpc",
            null,
            Duration.between(start, now),
            txHash,
            now
        );
    }
}
