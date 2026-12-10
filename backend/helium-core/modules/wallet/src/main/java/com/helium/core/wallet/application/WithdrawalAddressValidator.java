package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.Asset;
import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.HdWalletChain;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import com.helium.core.wallet.infrastructure.DepositAddressRepository;
import com.helium.core.wallet.infrastructure.HdWalletChainRepository;
import com.helium.core.wallet.infrastructure.HotColdPolicyRepository;
import com.helium.core.wallet.infrastructure.blockchain.HdAddressGenerator;
import java.math.BigInteger;
import java.util.Locale;
import java.util.Set;
import org.bitcoinj.core.Address;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.params.MainNetParams;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.web3j.crypto.Keys;

/** Validates and normalizes withdrawal destinations across native and token networks, rejecting self/burn addresses. */
@Component
public class WithdrawalAddressValidator {
    private static final String BASE58_ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    private static final Set<String> BLOCKED_DESTINATIONS = Set.of(
        "0x0000000000000000000000000000000000000000",
        "0x000000000000000000000000000000000000dead",
        "11111111111111111111111111111111"
    );

    private final BlockchainNetworkRepository networkRepository;
    private final HdWalletChainRepository hdWalletChainRepository;
    private final DepositAddressRepository depositAddressRepository;
    private final HotColdPolicyRepository hotColdPolicyRepository;

    public WithdrawalAddressValidator() {
        this(null, null, null, null);
    }

    @Autowired
    public WithdrawalAddressValidator(
        BlockchainNetworkRepository networkRepository,
        HdWalletChainRepository hdWalletChainRepository,
        DepositAddressRepository depositAddressRepository,
        HotColdPolicyRepository hotColdPolicyRepository
    ) {
        this.networkRepository = networkRepository;
        this.hdWalletChainRepository = hdWalletChainRepository;
        this.depositAddressRepository = depositAddressRepository;
        this.hotColdPolicyRepository = hotColdPolicyRepository;
    }

    public String validate(String assetCode, String networkCode, String destinationAddress) {
        String asset = Asset.normalizeCode(assetCode);
        String network = BlockchainNetwork.normalizeNetworkCode(networkCode);
        String address = BlockchainNetwork.requireText(destinationAddress, "destinationAddress", 160);
        String family = resolveFamily(asset, network);

        String normalized = switch (family) {
            case "BTC" -> validateBitcoin(asset, network, address);
            case "ETH" -> validateEthereum(address);
            case "SOL" -> validateSolana(address);
            default -> address;
        };
        rejectSelfOrBurnDestination(normalized);
        return normalized;
    }

    private String resolveFamily(String asset, String network) {
        if (networkRepository != null) {
            var opt = networkRepository.findById(network);
            if (opt.isPresent()) {
                return opt.get().networkFamily();
            }
        }
        if ("USDT_ERC20".equals(network)) {
            return "ETH";
        }
        if ("USDT_SPL".equals(network)) {
            return "SOL";
        }
        return asset;
    }

    private String validateBitcoin(String asset, String network, String address) {
        if ("BTC".equals(asset) && !"BTC".equals(network)) {
            throw new WalletValidationException("BTC withdrawals require the BTC network");
        }
        NetworkParameters params = hdWalletChainRepository == null
            ? MainNetParams.get()
            : hdWalletChainRepository.findByNetworkCode(network)
                .map(HdWalletChain::btcNetworkParams)
                .map(HdAddressGenerator::resolveBtcNetworkParams)
                .orElse(MainNetParams.get());
        try {
            return Address.fromString(params, address).toString();
        } catch (RuntimeException exception) {
            throw new WalletValidationException("invalid BTC withdrawal address");
        }
    }

    private static String validateEthereum(String address) {
        if (!address.matches("^0x[0-9a-fA-F]{40}$")) {
            throw new WalletValidationException("invalid ETH withdrawal address");
        }
        String body = address.substring(2);
        String checksumAddress;
        try {
            checksumAddress = Keys.toChecksumAddress(address);
        } catch (RuntimeException exception) {
            throw new WalletValidationException("invalid ETH withdrawal address");
        }
        boolean mixedCase = !body.equals(body.toLowerCase(Locale.ROOT)) && !body.equals(body.toUpperCase(Locale.ROOT));
        if (mixedCase && !checksumAddress.equals(address)) {
            throw new WalletValidationException("ETH withdrawal address has an invalid EIP-55 checksum");
        }
        return checksumAddress;
    }

    private static String validateSolana(String address) {
        if (decodeBase58(address).length != 32) {
            throw new WalletValidationException("invalid SOL withdrawal address");
        }
        return address;
    }

    private void rejectSelfOrBurnDestination(String normalizedAddress) {
        if (BLOCKED_DESTINATIONS.contains(normalizedAddress.toLowerCase(Locale.ROOT))) {
            throw new WalletValidationException("cannot withdraw to a burn or system program address");
        }
        if (depositAddressRepository != null && depositAddressRepository.existsByAddress(normalizedAddress)) {
            throw new WalletValidationException("cannot withdraw to an internal platform deposit address");
        }
        if (hotColdPolicyRepository != null
            && hotColdPolicyRepository.existsByHotAddressOrColdAddress(normalizedAddress, normalizedAddress)) {
            throw new WalletValidationException("cannot withdraw to an internal exchange custody address");
        }
    }

    private static byte[] decodeBase58(String value) {
        BigInteger number = BigInteger.ZERO;
        for (char character : value.toCharArray()) {
            int index = BASE58_ALPHABET.indexOf(character);
            if (index < 0) {
                throw new WalletValidationException("invalid SOL withdrawal address");
            }
            number = number.multiply(BigInteger.valueOf(58)).add(BigInteger.valueOf(index));
        }
        byte[] encoded = number.equals(BigInteger.ZERO) ? new byte[0] : unsignedBytes(number);
        int leadingZeros = 0;
        while (leadingZeros < value.length() && value.charAt(leadingZeros) == '1') {
            leadingZeros++;
        }
        byte[] decoded = new byte[leadingZeros + encoded.length];
        System.arraycopy(encoded, 0, decoded, leadingZeros, encoded.length);
        return decoded;
    }

    private static byte[] unsignedBytes(BigInteger number) {
        byte[] bytes = number.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            byte[] unsigned = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, unsigned, 0, unsigned.length);
            return unsigned;
        }
        return bytes;
    }
}
