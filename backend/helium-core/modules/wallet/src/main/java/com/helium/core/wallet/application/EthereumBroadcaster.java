package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.SignedTransaction;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.infrastructure.blockchain.EthereumRpcClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.web3j.crypto.Hash;
import org.web3j.utils.Numeric;

@Component
public class EthereumBroadcaster implements BlockchainBroadcastService {
    private final EthereumRpcClient rpcClient;
    private final Clock clock;

    public EthereumBroadcaster(EthereumRpcClient rpcClient, Clock clock) {
        this.rpcClient = rpcClient;
        this.clock = clock;
    }

    @Override
    public String assetCode() {
        return "ETH";
    }

    @Override
    public BroadcastResult broadcast(SignedTransaction tx) {
        if (!"SIGNED_EIP1559".equals(tx.format())) {
            throw new WalletValidationException("ETH broadcaster requires a signed EIP-1559 transaction");
        }
        String rawHex = tx.serializedPayload();
        String expectedTxHash = Numeric.toHexString(Hash.sha3(Numeric.hexStringToByteArray(rawHex)));
        Instant start = clock.instant();
        String rpcHash = rpcClient.sendRawTransaction(rawHex);
        String txHash = (rpcHash == null || rpcHash.isBlank()) ? expectedTxHash : rpcHash;
        Instant now = clock.instant();
        return new BroadcastResult(
            tx.withdrawalId(),
            tx.id(),
            tx.assetCode(),
            tx.networkCode(),
            txHash,
            "ETHEREUM_JSON_RPC",
            "ethereum-rpc",
            null,
            Duration.between(start, now),
            txHash,
            now
        );
    }
}
