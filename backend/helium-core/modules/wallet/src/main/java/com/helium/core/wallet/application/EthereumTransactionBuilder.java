package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.domain.Withdrawal;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import com.helium.core.wallet.infrastructure.blockchain.EthereumRpcClient;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.generated.Uint256;

@Component
public class EthereumTransactionBuilder implements UnsignedTransactionBuilder {
    private static final BigDecimal WEI_PER_ETH = new BigDecimal("1000000000000000000");

    private final EthereumRpcClient ethereumRpcClient;
    private final BlockchainNetworkRepository networkRepository;
    private final EthereumNonceAllocator nonceAllocator;
    private final String sourceAddress;

    public EthereumTransactionBuilder(
        EthereumRpcClient ethereumRpcClient,
        @Value("${helium.wallet.custody.eth.from-address:}") String sourceAddress
    ) {
        this(ethereumRpcClient, null, null, sourceAddress);
    }

    @Autowired
    public EthereumTransactionBuilder(
        EthereumRpcClient ethereumRpcClient,
        BlockchainNetworkRepository networkRepository,
        EthereumNonceAllocator nonceAllocator,
        @Value("${helium.wallet.custody.eth.from-address:}") String sourceAddress
    ) {
        this.ethereumRpcClient = ethereumRpcClient;
        this.networkRepository = networkRepository;
        this.nonceAllocator = nonceAllocator;
        this.sourceAddress = sourceAddress == null ? "" : sourceAddress.trim();
    }

    @Override
    public String assetCode() {
        return "ETH";
    }

    @Override
    public UnsignedTransactionDraft build(Withdrawal withdrawal, FeeTier feeTier) {
        BlockchainNetwork network = networkRepository == null
            ? null
            : networkRepository.findById(withdrawal.networkCode()).orElse(null);
        boolean isToken = network != null && network.isToken();
        if (!"ETH".equals(withdrawal.networkCode()) && (network == null || !"ETH".equals(network.networkFamily()))) {
            throw new WalletValidationException("ETH builder requires an ETH/EVM network");
        }
        if (sourceAddress.isBlank()) {
            throw new WalletValidationException("ETH custody source address is not configured");
        }
        if (sourceAddress.equalsIgnoreCase(withdrawal.destinationAddress())) {
            throw new WalletValidationException("ETH destination address cannot equal hot custody source address");
        }

        String toAddress;
        BigInteger valueWei;
        String calldata;
        String format;

        if (isToken) {
            int decimals = network.tokenDecimals() == null ? 6 : network.tokenDecimals();
            BigInteger tokenUnits;
            try {
                tokenUnits = withdrawal.amount().movePointRight(decimals).toBigIntegerExact();
            } catch (ArithmeticException ex) {
                throw new WalletValidationException("ERC-20 withdrawal amount precision exceeds " + decimals + " decimals");
            }
            if (ethereumRpcClient.getErc20BalanceRaw(network.tokenContractAddress(), sourceAddress).compareTo(tokenUnits) < 0) {
                throw new WalletValidationException("ETH custody hot wallet has insufficient " + network.assetCode() + " token balance");
            }
            Function transferFn = new Function(
                "transfer",
                List.of(new Address(withdrawal.destinationAddress()), new Uint256(tokenUnits)),
                List.of()
            );
            toAddress = network.tokenContractAddress();
            valueWei = BigInteger.ZERO;
            calldata = FunctionEncoder.encode(transferFn);
            format = "ERC20_EIP1559_JSON";
        } else {
            try {
                valueWei = withdrawal.amount().multiply(WEI_PER_ETH).toBigIntegerExact();
            } catch (ArithmeticException exception) {
                throw new WalletValidationException("ETH withdrawal amount cannot be represented in wei");
            }
            toAddress = withdrawal.destinationAddress();
            calldata = "0x";
            format = "EIP1559_JSON";
        }

        var data = ethereumRpcClient.transactionData(sourceAddress, toAddress, valueWei, calldata, feeTier);
        BigInteger nonce = nonceAllocator != null
            ? nonceAllocator.allocateWithdrawalNonce(sourceAddress, data.chainId().longValueExact(), withdrawal.id(), data.nonce())
            : data.nonce();
        BigInteger feeWei = data.gasLimit().multiply(data.maxFeePerGas());
        BigInteger totalEthRequired = valueWei.add(feeWei);
        if (ethereumRpcClient.getBalanceWei(sourceAddress).compareTo(totalEthRequired) < 0) {
            throw new WalletValidationException("ETH custody source address has insufficient native ETH for withdrawal/gas");
        }

        String payload = "{\"type\":\"EIP-1559\",\"chainId\":\"" + data.chainId()
            + "\",\"nonce\":\"" + nonce
            + "\",\"gasLimit\":\"" + data.gasLimit()
            + "\",\"maxFeePerGas\":\"" + data.maxFeePerGas()
            + "\",\"maxPriorityFeePerGas\":\"" + data.maxPriorityFeePerGas()
            + "\",\"from\":\"" + sourceAddress
            + "\",\"to\":\"" + toAddress
            + "\",\"value\":\"" + valueWei
            + "\",\"data\":\"" + calldata + "\"}";
        return new UnsignedTransactionDraft(
            format,
            "eth-eip1559-v2",
            payload,
            null,
            nonce.longValueExact(),
            null,
            new BigDecimal(feeWei).divide(WEI_PER_ETH),
            "{\"feeTier\":\"" + feeTier + "\",\"source\":\"" + sourceAddress + "\",\"network\":\"" + withdrawal.networkCode() + "\"}"
        );
    }
}
