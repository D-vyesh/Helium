package com.helium.core.wallet.infrastructure.blockchain;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import org.bitcoinj.core.Address;
import org.bitcoinj.core.Base58;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.crypto.DeterministicKey;
import org.bitcoinj.crypto.HDKeyDerivation;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.params.RegTestParams;
import org.bitcoinj.params.TestNet3Params;
import org.bitcoinj.script.Script;
import org.springframework.stereotype.Component;
import org.web3j.crypto.Hash;
import org.web3j.crypto.Keys;
import org.web3j.utils.Numeric;

@Component
public class HdAddressGenerator {
    private static final int ZPUB_HEADER = 0x04b24746;
    private static final int VPUB_HEADER = 0x045f1cf6;
    private static final int XPUB_HEADER = 0x0488b21e;
    private static final int TPUB_HEADER = 0x043587cf;

    /**
     * Derives a child address using MAINNET defaults.
     */
    public String deriveAddress(String networkId, String xpubBase58, int childIndex) {
        return deriveAddress(networkId, xpubBase58, childIndex, "MAINNET");
    }

    /**
     * Derives a real spendable child deposit address for BTC (P2WPKH Bech32) or ETH (Keccak-256 EIP-55).
     * Ed25519 (SOL) public keys cannot be non-hardened derived from an xpub and are rejected.
     */
    public String deriveAddress(String networkId, String xpubBase58, int childIndex, String btcNetworkProfile) {
        if (xpubBase58 == null || xpubBase58.isBlank()) {
            throw new IllegalArgumentException("xpub is required");
        }
        if (childIndex < 0) {
            throw new IllegalArgumentException("childIndex must be non-negative");
        }
        String normalizedNetwork = networkId == null ? "" : networkId.trim().toUpperCase(Locale.ROOT);
        if ("SOL".equals(normalizedNetwork) || "USDT_SPL".equals(normalizedNetwork)) {
            throw new UnsupportedOperationException(
                "Solana uses Ed25519 (SLIP-0010 hardened only); public child keys cannot be derived from BIP-32 xpub"
            );
        }
        if ("BTC".equals(normalizedNetwork) || normalizedNetwork.startsWith("BTC_")) {
            NetworkParameters params = resolveBtcNetworkParams(btcNetworkProfile);
            String standardExtKey = normalizeBitcoinExtKey(xpubBase58.trim(), params);
            DeterministicKey parentKey = DeterministicKey.deserializeB58(standardExtKey, params);
            DeterministicKey childKey = HDKeyDerivation.deriveChildKey(parentKey, childIndex);
            return Address.fromKey(params, childKey, Script.ScriptType.P2WPKH).toString();
        }
        if ("ETH".equals(normalizedNetwork) || "USDT_ERC20".equals(normalizedNetwork) || normalizedNetwork.startsWith("ETH_")) {
            DeterministicKey parentKey = DeterministicKey.deserializeB58(xpubBase58.trim(), MainNetParams.get());
            DeterministicKey childKey = HDKeyDerivation.deriveChildKey(parentKey, childIndex);
            byte[] uncompressed = childKey.getPubKeyPoint().getEncoded(false);
            byte[] pubKeyNoPrefix = Arrays.copyOfRange(uncompressed, 1, uncompressed.length);
            byte[] hash = Hash.sha3(pubKeyNoPrefix);
            byte[] addressBytes = Arrays.copyOfRange(hash, hash.length - 20, hash.length);
            return Keys.toChecksumAddress(Numeric.toHexString(addressBytes));
        }
        throw new IllegalArgumentException("Unsupported HD network: " + networkId);
    }

    public static boolean isValidEvmAddress(String address) {
        if (address == null || !address.matches("^0x[0-9a-fA-F]{40}$")) {
            return false;
        }
        String hex = address.substring(2);
        if (hex.chars().allMatch(c -> c == '0')) {
            return false;
        }
        boolean hasLower = hex.chars().anyMatch(c -> c >= 'a' && c <= 'f');
        boolean hasUpper = hex.chars().anyMatch(c -> c >= 'A' && c <= 'F');
        if (hasLower && hasUpper) {
            return Keys.toChecksumAddress(address).equals(address);
        }
        return true;
    }

    public static NetworkParameters resolveBtcNetworkParams(String btcNetworkProfile) {
        String normalized = btcNetworkProfile == null ? "MAINNET" : btcNetworkProfile.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "TESTNET", "TESTNET3", "SIGNET" -> TestNet3Params.get();
            case "REGTEST" -> RegTestParams.get();
            default -> MainNetParams.get();
        };
    }

    private static String normalizeBitcoinExtKey(String extKey, NetworkParameters params) {
        byte[] decoded = Base58.decodeChecked(extKey);
        if (decoded.length < 4) {
            throw new IllegalArgumentException("Invalid extended public key length");
        }
        int header = ByteBuffer.wrap(decoded, 0, 4).getInt();
        if (header == ZPUB_HEADER) {
            byte[] converted = Arrays.copyOf(decoded, decoded.length);
            ByteBuffer.wrap(converted, 0, 4).putInt(params instanceof MainNetParams ? XPUB_HEADER : TPUB_HEADER);
            return Base58.encodeChecked(converted[0] & 0xff, Arrays.copyOfRange(converted, 1, converted.length));
        }
        if (header == VPUB_HEADER) {
            byte[] converted = Arrays.copyOf(decoded, decoded.length);
            ByteBuffer.wrap(converted, 0, 4).putInt(TPUB_HEADER);
            return Base58.encodeChecked(converted[0] & 0xff, Arrays.copyOfRange(converted, 1, converted.length));
        }
        return extKey;
    }
}
