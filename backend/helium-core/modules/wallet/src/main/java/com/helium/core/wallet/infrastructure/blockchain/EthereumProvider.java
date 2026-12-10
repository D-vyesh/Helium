package com.helium.core.wallet.infrastructure.blockchain;

import com.helium.core.wallet.domain.Withdrawal;
import com.helium.core.wallet.infrastructure.rpc.CircuitBreakerClient;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.methods.response.EthBlockNumber;
import org.web3j.protocol.core.methods.response.EthGetTransactionReceipt;
import org.web3j.protocol.core.methods.response.EthSendTransaction;
import org.web3j.protocol.core.methods.response.EthTransaction;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.protocol.http.HttpService;
import org.web3j.utils.Numeric;

/**
 * Ethereum blockchain provider integration via Web3j.
 */
@Component
public class EthereumProvider implements BlockchainProvider {
    private static final Logger log = LoggerFactory.getLogger(EthereumProvider.class);

    private final EthereumDepositScanner depositScanner;
    private final CircuitBreakerClient circuitBreaker;
    private final EthereumRpcClient rpcClient;
    private final com.helium.core.wallet.infrastructure.HdWalletChainRepository hdWalletRepo;
    private final HdAddressGenerator hdGenerator;

    public EthereumProvider(EthereumDepositScanner depositScanner, 
                            CircuitBreakerClient circuitBreaker,
                            EthereumRpcClient rpcClient,
                            com.helium.core.wallet.infrastructure.HdWalletChainRepository hdWalletRepo,
                            HdAddressGenerator hdGenerator) {
        this.depositScanner = depositScanner;
        this.circuitBreaker = circuitBreaker;
        this.rpcClient = rpcClient;
        this.hdWalletRepo = hdWalletRepo;
        this.hdGenerator = hdGenerator;
    }

    @Override
    public String networkId() {
        return "ETH";
    }

    @Override
    public String generateAddress(String asset, UUID userId) {
        return generateManagedAddress(asset, "ETH", userId).address();
    }

    @Override
    public GeneratedDepositAddress generateManagedAddress(String asset, String networkCode, UUID userId) {
        log.info("Generating deterministic ETH/EVM deposit address for user {} on {}", userId, networkCode);
        var chain = hdWalletRepo.findByNetworkCodeForUpdate("ETH")
            .orElseThrow(() -> new IllegalStateException("ETH HD Wallet not configured"));
        int index = chain.allocateNextIndex();
        hdWalletRepo.save(chain);
        String address = hdGenerator.deriveAddress("ETH", chain.xpub(), index);
        return new GeneratedDepositAddress(address, index, null, null);
    }

    @Override
    public List<DetectedDeposit> scanForDeposits(long startBlock, long endBlock) {
        log.debug("Scanning ETH blocks {} to {}", startBlock, endBlock);
        return depositScanner.scan(startBlock, endBlock);
    }

    @Override
    public List<DetectedDeposit> scanForDeposits(com.helium.core.wallet.domain.BlockchainNetwork network, long startBlock, long endBlock) {
        if (network == null) {
            return scanForDeposits(startBlock, endBlock);
        }
        log.debug("Scanning {} blocks {} to {}", network.networkCode(), startBlock, endBlock);
        return depositScanner.scan(network.networkCode(), startBlock, endBlock);
    }

    @Override
    public void verifyExpectedChainId(com.helium.core.wallet.domain.BlockchainNetwork network) {
        if (network != null) {
            rpcClient.verifyChainIdentity(network.expectedChainId());
        }
    }

    @Override
    public java.math.BigDecimal getAddressBalance(String assetCode, String networkCode, String address) {
        if ("ETH".equalsIgnoreCase(assetCode)) {
            return org.web3j.utils.Convert.fromWei(new java.math.BigDecimal(rpcClient.getBalanceWei(address)), org.web3j.utils.Convert.Unit.ETHER);
        }
        return java.math.BigDecimal.ZERO;
    }

    @Override
    public byte[] buildAndSignWithdrawal(Withdrawal withdrawal) {
        throw new UnsupportedOperationException(
            "ETH withdrawal signing requires a configured transaction builder and signer"
        );
    }

    @Override
    public String broadcastTransaction(byte[] signedTx) {
        log.info("Broadcasting ETH transaction via EthereumRpcClient");
        return rpcClient.sendRawTransaction(rawTransactionHex(signedTx));
    }

    @Override
    public long getConfirmations(String txHash) {
        return rpcClient.getConfirmations(txHash);
    }

    @Override
    public long getLatestBlockHeight() {
        return rpcClient.getLatestBlockHeight();
    }

    @Override
    public CanonicalBlockReference getCanonicalBlock(long height) {
        return rpcClient.getCanonicalBlock(height);
    }

    private static BigInteger latestBlockNumber(Web3j web3j) throws java.io.IOException {
        EthBlockNumber response = web3j.ethBlockNumber().send();
        if (response.hasError()) {
            throw new IllegalStateException("eth_blockNumber failed: " + response.getError().getMessage());
        }
        return response.getBlockNumber();
    }

    private static String rawTransactionHex(byte[] signedTx) {
        if (signedTx == null || signedTx.length == 0) {
            throw new IllegalArgumentException("signedTx is required");
        }
        String ascii = new String(signedTx, StandardCharsets.US_ASCII).trim();
        if (ascii.startsWith("0x") && Numeric.containsHexPrefix(ascii)) {
            return ascii;
        }
        return Numeric.toHexString(signedTx);
    }
}
