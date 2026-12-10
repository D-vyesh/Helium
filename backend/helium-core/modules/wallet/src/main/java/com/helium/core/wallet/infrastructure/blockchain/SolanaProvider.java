package com.helium.core.wallet.infrastructure.blockchain;

import com.helium.core.wallet.application.SolAddressPoolService;
import com.helium.core.wallet.domain.DepositAddress;
import com.helium.core.wallet.domain.DepositAddressStatus;
import com.helium.core.wallet.domain.Withdrawal;
import com.helium.core.wallet.infrastructure.DepositAddressRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class SolanaProvider implements BlockchainProvider {
    private static final Logger log = LoggerFactory.getLogger(SolanaProvider.class);

    private final SolanaRpcClient rpcClient;
    private final com.helium.core.wallet.infrastructure.HdWalletChainRepository hdWalletRepo;
    private final HdAddressGenerator hdGenerator;
    private final DepositAddressRepository addressRepository;
    private final SolAddressPoolService addressPoolService;

    public SolanaProvider(SolanaRpcClient rpcClient,
                          com.helium.core.wallet.infrastructure.HdWalletChainRepository hdWalletRepo,
                          HdAddressGenerator hdGenerator,
                          DepositAddressRepository addressRepository) {
        this(rpcClient, hdWalletRepo, hdGenerator, addressRepository, null);
    }

    @Autowired
    public SolanaProvider(SolanaRpcClient rpcClient,
                          com.helium.core.wallet.infrastructure.HdWalletChainRepository hdWalletRepo,
                          HdAddressGenerator hdGenerator,
                          DepositAddressRepository addressRepository,
                          SolAddressPoolService addressPoolService) {
        this.rpcClient = rpcClient;
        this.hdWalletRepo = hdWalletRepo;
        this.hdGenerator = hdGenerator;
        this.addressRepository = addressRepository;
        this.addressPoolService = addressPoolService;
    }

    @Override
    public String networkId() {
        return "SOL";
    }

    @Override
    public String generateAddress(String asset, UUID userId) {
        return generateManagedAddress(asset, "SOL", userId).address();
    }

    @Override
    public GeneratedDepositAddress generateManagedAddress(String asset, String networkCode, UUID userId) {
        if (addressPoolService == null) {
            throw new IllegalStateException("SolAddressPoolService is required to allocate real Ed25519 deposit addresses");
        }
        log.info("Allocating pre-provisioned Ed25519 custody deposit address for user {} on {}", userId, networkCode);
        SolAddressPoolService.DepositAddressAllocation allocation = addressPoolService.allocateAddress(userId, networkCode);
        return new GeneratedDepositAddress(
            allocation.address(),
            allocation.derivationIndex(),
            allocation.keyAlias(),
            allocation.custodyProvider()
        );
    }

    @Override
    public List<DetectedDeposit> scanForDeposits(long startBlock, long endBlock) {
        log.debug("Scanning SOL slots {} to {}", startBlock, endBlock);
        return rpcClient.scanSlotRange(startBlock, endBlock, activeSolanaAddresses());
    }

    @Override
    public List<DetectedDeposit> scanForDeposits(com.helium.core.wallet.domain.BlockchainNetwork network, long startBlock, long endBlock) {
        if (network == null) {
            return scanForDeposits(startBlock, endBlock);
        }
        Map<String, String> watched = addressRepository.findAllByNetworkCodeAndStatus(network.networkCode(), DepositAddressStatus.ACTIVE).stream()
            .map(DepositAddress::address)
            .distinct()
            .collect(Collectors.toMap(addr -> addr, addr -> addr, (left, right) -> left));
        if (watched.isEmpty()) {
            return List.of();
        }
        if (network.isToken()) {
            return rpcClient.scanSlotRange(startBlock, endBlock, watched, List.of(network))
                .stream()
                .filter(d -> network.networkCode().equals(d.networkId()))
                .toList();
        }
        return rpcClient.scanSlotRange(startBlock, endBlock, watched, List.of());
    }

    @Override
    public void verifyExpectedChainId(com.helium.core.wallet.domain.BlockchainNetwork network) {
        if (network != null) {
            rpcClient.verifyChainIdentity(network.expectedChainId());
        }
    }

    @Override
    public java.math.BigDecimal getAddressBalance(String assetCode, String networkCode, String address) {
        if ("SOL".equalsIgnoreCase(assetCode)) {
            return rpcClient.getBalance(address);
        }
        return java.math.BigDecimal.ZERO;
    }

    @Override
    public byte[] buildAndSignWithdrawal(Withdrawal withdrawal) {
        throw new UnsupportedOperationException(
            "SOL withdrawal signing requires message construction and a configured signer"
        );
    }

    @Override
    public String broadcastTransaction(byte[] signedTx) {
        log.info("Broadcasting SOL transaction");
        return rpcClient.sendTransaction(signedTx);
    }

    @Override
    public long getConfirmations(String txHash) {
        return rpcClient.getConfirmations(txHash);
    }

    @Override
    public long getLatestBlockHeight() {
        return rpcClient.getSlot();
    }

    @Override
    public CanonicalBlockReference getCanonicalBlock(long height) {
        return rpcClient.getCanonicalBlock(height);
    }

    private Map<String, String> activeSolanaAddresses() {
        return addressRepository.findAllByNetworkCodeInAndStatus(List.of("SOL", "USDT_SPL"), DepositAddressStatus.ACTIVE).stream()
            .map(DepositAddress::address)
            .distinct()
            .collect(Collectors.toMap(addr -> addr, addr -> addr, (left, right) -> left));
    }
}
