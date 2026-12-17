package com.helium.core.wallet.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.WalletValidationException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bitcoinj.core.Base58;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.crypto.DeterministicKey;
import org.bitcoinj.crypto.HDKeyDerivation;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.params.RegTestParams;
import org.bitcoinj.params.TestNet3Params;
import org.bitcoinj.script.Script;
import org.bitcoinj.script.ScriptBuilder;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.web3j.crypto.ECKeyPair;
import org.web3j.crypto.Keys;

/**
 * Local development / testnet / certification HD signer for Regtest, Anvil, and public testnets.
 * Strictly disabled in production and staging profiles by Spring profile and ProductionReadinessValidator.
 */
@Component
@Profile({"local", "test", "certification"})
@ConditionalOnProperty(prefix = "helium.wallet.custody.local-dev", name = "enabled", havingValue = "true")
public class LocalDevHdCustodyProvider implements CustodyProvider {
    private static final Pattern DEPOSIT_ALIAS_INDEX = Pattern.compile(".*/deposit/(\\d+)$");
    private static final int ZPRV_HEADER = 0x04b2430c;
    private static final int VPRV_HEADER = 0x045f18bc;
    private static final int XPRV_HEADER = 0x0488ade4;
    private static final int TPRV_HEADER = 0x04358394;
    private static final int DEFAULT_PSBT_DERIVATION_SCAN_LIMIT = 1000;

    private final Environment environment;
    private final ObjectMapper objectMapper;
    private final String btcXprv;
    private final String btcNetworkProfile;
    private final String ethXprv;
    private final String ethHotPrivateKeyHex;
    private final String solSecretHex;
    private final int maxDerivedScan;

    public LocalDevHdCustodyProvider(
        Environment environment,
        ObjectMapper objectMapper,
        String btcXprv,
        String btcNetworkProfile,
        String ethXprv,
        String ethHotPrivateKeyHex,
        String solSecretHex
    ) {
        this(environment, objectMapper, btcXprv, btcNetworkProfile, ethXprv, ethHotPrivateKeyHex, solSecretHex, DEFAULT_PSBT_DERIVATION_SCAN_LIMIT);
    }

    @Autowired
    public LocalDevHdCustodyProvider(
        Environment environment,
        ObjectMapper objectMapper,
        @Value("${helium.wallet.custody.local-dev.btc-xprv:}") String btcXprv,
        @Value("${helium.wallet.custody.local-dev.btc-network:TESTNET3}") String btcNetworkProfile,
        @Value("${helium.wallet.custody.local-dev.eth-xprv:}") String ethXprv,
        @Value("${helium.wallet.custody.local-dev.eth-hot-private-key:}") String ethHotPrivateKeyHex,
        @Value("${helium.wallet.custody.local-dev.sol-secret:}") String solSecretHex,
        @Value("${helium.wallet.custody.local-dev.psbt-scan-limit:1000}") int maxDerivedScan
    ) {
        this.environment = environment;
        this.objectMapper = objectMapper;
        this.btcXprv = clean(btcXprv);
        this.btcNetworkProfile = btcNetworkProfile == null || btcNetworkProfile.isBlank() ? "TESTNET3" : btcNetworkProfile.trim().toUpperCase(Locale.ROOT);
        this.ethXprv = clean(ethXprv);
        this.ethHotPrivateKeyHex = clean(ethHotPrivateKeyHex);
        this.solSecretHex = clean(solSecretHex);
        this.maxDerivedScan = Math.max(10, maxDerivedScan);
        rejectRestrictedProfile();
    }

    @Override
    public SigningResult sign(SigningRequest request) {
        rejectRestrictedProfile();
        if (!isHealthy()) {
            throw new UnsupportedOperationException("Local dev HD custody provider has no keys configured");
        }
        Instant start = Instant.now();
        if (request.signingAlgorithm() == SigningAlgorithm.BTC_PSBT) {
            String signedPsbt = signBtcPsbt(request);
            return new SigningResult(providerName(), signedPsbt, signedPsbt, Duration.between(start, Instant.now()));
        }
        if (request.signingAlgorithm() == SigningAlgorithm.ED25519) {
            String sigB64 = signEd25519(request.payloadBase64());
            return new SigningResult(providerName(), sigB64, sigB64, Duration.between(start, Instant.now()));
        }
        if (request.signingAlgorithm() == SigningAlgorithm.SECP256K1_ECDSA) {
            String sig = signSecp256k1(request);
            return new SigningResult(providerName(), sig, sig, Duration.between(start, Instant.now()));
        }
        throw new UnsupportedOperationException("Unsupported signing algorithm: " + request.signingAlgorithm());
    }

    @Override
    public boolean isHealthy() {
        if (isRestrictedProfile()) {
            return false;
        }
        return !btcXprv.isBlank() || !ethXprv.isBlank() || !ethHotPrivateKeyHex.isBlank() || !solSecretHex.isBlank();
    }

    @Override
    public String providerName() {
        return "LOCAL_DEV_HD";
    }

    private String signSecp256k1(SigningRequest request) {
        if ("BTC".equalsIgnoreCase(request.assetCode())) {
            ECKey btcKey = resolveBtcSigningKey(request.keyAlias());
            List<String> multiInputDigests = extractMultiInputDigests(request.metadata());
            if (!multiInputDigests.isEmpty()) {
                List<String> sigs = new ArrayList<>();
                for (String digestHex : multiInputDigests) {
                    byte[] digest = CryptoEncoding.decodeHex(digestHex, "inputDigest");
                    sigs.add(Base64.getEncoder().encodeToString(btcKey.sign(Sha256Hash.wrap(digest)).encodeToDER()));
                }
                try {
                    return objectMapper.writeValueAsString(sigs);
                } catch (Exception ex) {
                    throw new IllegalStateException("Failed to serialize multi-input signatures", ex);
                }
            }
            byte[] digest = Base64.getDecoder().decode(request.payloadBase64());
            return Base64.getEncoder().encodeToString(btcKey.sign(Sha256Hash.wrap(digest)).encodeToDER());
        }

        ECKey ethKey = resolveEthSigningKey(request);
        byte[] digest = Base64.getDecoder().decode(request.payloadBase64());
        ECKey.ECDSASignature sig = ethKey.sign(Sha256Hash.wrap(digest));
        return Base64.getEncoder().encodeToString(sig.encodeToDER());
    }

    private String signEd25519(String payloadBase64) {
        if (solSecretHex.isBlank()) {
            throw new UnsupportedOperationException("Local dev SOL secret key is not configured");
        }
        byte[] raw = CryptoEncoding.decodeHex(solSecretHex, "solSecret");
        if (raw.length != 32 && raw.length != 64) {
            throw new WalletValidationException("Local dev SOL secret must be 32-byte seed or 64-byte keypair hex");
        }
        byte[] seed = raw.length == 64 ? Arrays.copyOf(raw, 32) : raw;
        byte[] message = Base64.getDecoder().decode(payloadBase64);
        Ed25519Signer signer = new Ed25519Signer();
        signer.init(true, new Ed25519PrivateKeyParameters(seed, 0));
        signer.update(message, 0, message.length);
        return Base64.getEncoder().encodeToString(signer.generateSignature());
    }

    private ECKey resolveEthSigningKey(SigningRequest request) {
        Integer depositIndex = parseDepositIndex(request.keyAlias());
        if (depositIndex != null) {
            if (ethXprv.isBlank()) {
                throw new UnsupportedOperationException("Local dev ETH xprv is required to sign derived deposit sweeps");
            }
            DeterministicKey parent = DeterministicKey.deserializeB58(ethXprv, MainNetParams.get());
            return ECKey.fromPrivate(HDKeyDerivation.deriveChildKey(parent, depositIndex).getPrivKeyBytes(), false);
        }
        String fromAddress = extractFromAddress(request.unsignedTransaction());
        if (!ethHotPrivateKeyHex.isBlank()) {
            ECKey hotKey = ECKey.fromPrivate(CryptoEncoding.decodeHex(ethHotPrivateKeyHex, "ethHotPrivateKey"), false);
            if (fromAddress == null || evmAddressOf(hotKey).equalsIgnoreCase(fromAddress)) {
                return hotKey;
            }
        }
        if (!ethXprv.isBlank()) {
            DeterministicKey parent = DeterministicKey.deserializeB58(ethXprv, MainNetParams.get());
            ECKey direct = ECKey.fromPrivate(parent.getPrivKeyBytes(), false);
            if (fromAddress == null || evmAddressOf(direct).equalsIgnoreCase(fromAddress)) {
                return direct;
            }
            for (int i = 0; i < maxDerivedScan; i++) {
                ECKey child = ECKey.fromPrivate(HDKeyDerivation.deriveChildKey(parent, i).getPrivKeyBytes(), false);
                if (evmAddressOf(child).equalsIgnoreCase(fromAddress)) {
                    return child;
                }
            }
        }
        if (!ethHotPrivateKeyHex.isBlank()) {
            return ECKey.fromPrivate(CryptoEncoding.decodeHex(ethHotPrivateKeyHex, "ethHotPrivateKey"), false);
        }
        throw new UnsupportedOperationException("Local dev ETH signing key is not configured");
    }

    private ECKey resolveBtcSigningKey(String keyAlias) {
        if (btcXprv.isBlank()) {
            throw new UnsupportedOperationException("Local dev BTC xprv is not configured");
        }
        NetworkParameters params = resolveBtcParams(btcNetworkProfile);
        DeterministicKey parent = DeterministicKey.deserializeB58(normalizeBitcoinPrivExtKey(btcXprv, params), params);
        Integer depositIndex = parseDepositIndex(keyAlias);
        if (depositIndex != null) {
            return ECKey.fromPrivate(HDKeyDerivation.deriveChildKey(parent, depositIndex).getPrivKeyBytes(), true);
        }
        return ECKey.fromPrivate(parent.getPrivKeyBytes(), true);
    }

    private String signBtcPsbt(SigningRequest request) {
        if (btcXprv.isBlank()) {
            throw new UnsupportedOperationException("Local dev BTC xprv is not configured");
        }
        NetworkParameters params = resolveBtcParamsFromMetadata(request.metadata());
        DeterministicKey parent = DeterministicKey.deserializeB58(normalizeBitcoinPrivExtKey(btcXprv, params), params);
        byte[] psbtBytes = Bip174Psbt.decodeBase64(request.unsignedTransaction());
        Bip174Psbt.ParsedPsbt parsed = Bip174Psbt.parse(psbtBytes, params);

        Map<String, ECKey> p2wpkhHashToKey = new LinkedHashMap<>();
        ECKey parentKey = ECKey.fromPrivate(parent.getPrivKeyBytes(), true);
        p2wpkhHashToKey.put(CryptoEncoding.hex(org.bitcoinj.core.Utils.sha256hash160(parentKey.getPubKey())), parentKey);
        for (int idx = 0; idx < maxDerivedScan; idx++) {
            ECKey child = ECKey.fromPrivate(HDKeyDerivation.deriveChildKey(parent, idx).getPrivKeyBytes(), true);
            p2wpkhHashToKey.put(CryptoEncoding.hex(org.bitcoinj.core.Utils.sha256hash160(child.getPubKey())), child);
        }

        for (int i = 0; i < parsed.inputs().size(); i++) {
            Bip174Psbt.WitnessUtxo utxo = parsed.witnessUtxo(i, params);
            byte[] script = utxo.scriptBytes();
            if (script.length != 22 || script[0] != 0x00 || script[1] != 0x14) {
                throw new WalletValidationException("PSBT input " + i + " is not native SegWit P2WPKH");
            }
            String pubKeyHashHex = CryptoEncoding.hex(Arrays.copyOfRange(script, 2, 22));
            ECKey signingKey = p2wpkhHashToKey.get(pubKeyHashHex);
            if (signingKey == null) {
                throw new WalletValidationException("Local dev BTC xprv could not match PSBT input " + i + " within scan window");
            }
            Script scriptCode = ScriptBuilder.createP2PKHOutputScript(Arrays.copyOfRange(script, 2, 22));
            Sha256Hash sighash = parsed.tx().hashForWitnessSignature(i, scriptCode, utxo.amount(), Transaction.SigHash.ALL, false);
            ECKey.ECDSASignature sig = signingKey.sign(sighash);
            byte[] der = sig.encodeToDER();
            byte[] sigWithType = Arrays.copyOf(der, der.length + 1);
            sigWithType[der.length] = 0x01; // SIGHASH_ALL

            byte[] compressedPub = signingKey.getPubKey();
            byte[] partialKey = new byte[1 + compressedPub.length];
            partialKey[0] = 0x02;
            System.arraycopy(compressedPub, 0, partialKey, 1, compressedPub.length);
            parsed.inputs().get(i).put(new Bip174Psbt.ByteKey(partialKey), sigWithType);
        }
        return Base64.getEncoder().encodeToString(Bip174Psbt.serialize(parsed));
    }

    private NetworkParameters resolveBtcParamsFromMetadata(String metadata) {
        if (metadata != null) {
            String lower = metadata.toLowerCase(Locale.ROOT);
            if (lower.contains("regtest")) {
                return RegTestParams.get();
            }
            if (lower.contains("testnet") || lower.contains("signet")) {
                return TestNet3Params.get();
            }
            if (lower.contains("mainnet")) {
                return MainNetParams.get();
            }
        }
        return resolveBtcParams(btcNetworkProfile);
    }

    private static NetworkParameters resolveBtcParams(String profile) {
        return switch (profile) {
            case "REGTEST" -> RegTestParams.get();
            case "MAINNET" -> MainNetParams.get();
            default -> TestNet3Params.get();
        };
    }

    private static String normalizeBitcoinPrivExtKey(String extKey, NetworkParameters params) {
        byte[] decoded = Base58.decodeChecked(extKey);
        if (decoded.length < 4) {
            throw new IllegalArgumentException("Invalid extended private key length");
        }
        int header = ByteBuffer.wrap(decoded, 0, 4).getInt();
        if (header == ZPRV_HEADER) {
            byte[] converted = Arrays.copyOf(decoded, decoded.length);
            ByteBuffer.wrap(converted, 0, 4).putInt(params instanceof MainNetParams ? XPRV_HEADER : TPRV_HEADER);
            return Base58.encodeChecked(converted[0] & 0xff, Arrays.copyOfRange(converted, 1, converted.length));
        }
        if (header == VPRV_HEADER) {
            byte[] converted = Arrays.copyOf(decoded, decoded.length);
            ByteBuffer.wrap(converted, 0, 4).putInt(TPRV_HEADER);
            return Base58.encodeChecked(converted[0] & 0xff, Arrays.copyOfRange(converted, 1, converted.length));
        }
        return extKey;
    }

    private String extractFromAddress(String unsignedJson) {
        if (unsignedJson == null || !unsignedJson.trim().startsWith("{")) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(unsignedJson);
            String from = node.path("from").asText("");
            return from.isBlank() ? null : from;
        } catch (Exception ignored) {
            return null;
        }
    }

    private List<String> extractMultiInputDigests(String metadata) {
        if (metadata == null || !metadata.contains("inputDigestsHex")) {
            return List.of();
        }
        try {
            JsonNode arr = objectMapper.readTree(metadata).path("inputDigestsHex");
            if (arr.isArray()) {
                List<String> digests = new ArrayList<>();
                arr.forEach(item -> digests.add(item.asText()));
                return digests;
            }
        } catch (Exception ignored) {
            // ignore
        }
        return List.of();
    }

    private static String evmAddressOf(ECKey key) {
        ECKeyPair pair = ECKeyPair.create(key.getPrivKey());
        return Keys.toChecksumAddress("0x" + Keys.getAddress(pair));
    }

    private static Integer parseDepositIndex(String keyAlias) {
        if (keyAlias == null) {
            return null;
        }
        Matcher matcher = DEPOSIT_ALIAS_INDEX.matcher(keyAlias.trim());
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : null;
    }

    private void rejectRestrictedProfile() {
        if (isRestrictedProfile()) {
            throw new IllegalStateException("LocalDevHdCustodyProvider is forbidden in production and staging profiles");
        }
    }

    private boolean isRestrictedProfile() {
        return environment != null && environment.acceptsProfiles(Profiles.of("production", "staging"));
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }
}
