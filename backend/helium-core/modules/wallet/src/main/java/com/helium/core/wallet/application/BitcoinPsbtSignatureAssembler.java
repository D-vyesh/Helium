package com.helium.core.wallet.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.UnsignedTransaction;
import com.helium.core.wallet.domain.WalletValidationException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.params.RegTestParams;
import org.bitcoinj.params.TestNet3Params;
import org.bitcoinj.script.Script;
import org.bitcoinj.script.ScriptBuilder;
import org.bouncycastle.asn1.ASN1InputStream;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.ASN1Sequence;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class BitcoinPsbtSignatureAssembler implements TransactionSignatureAssembler {
    private static final BigInteger SECP256K1_N = ECKey.CURVE.getN();
    private static final BigInteger HALF_CURVE_ORDER = ECKey.HALF_CURVE_ORDER;

    private final ObjectMapper objectMapper;

    public BitcoinPsbtSignatureAssembler() {
        this(new ObjectMapper());
    }

    @Autowired
    public BitcoinPsbtSignatureAssembler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String assetCode() {
        return "BTC";
    }

    @Override
    public SigningRequest prepare(UnsignedTransaction unsignedTransaction, CustodyKey custodyKey) {
        if (custodyKey.algorithm() != SigningAlgorithm.BTC_PSBT && custodyKey.algorithm() != SigningAlgorithm.SECP256K1_ECDSA) {
            throw new WalletValidationException("BTC custody key must use BTC_PSBT or SECP256K1_ECDSA signing");
        }
        String psbtBase64 = unsignedTransaction.psbt();
        if (psbtBase64 == null || psbtBase64.isBlank()) {
            throw new WalletValidationException("BTC unsigned transaction is missing its PSBT");
        }
        byte[] psbtBytes = Bip174Psbt.decodeBase64(psbtBase64);
        if (custodyKey.algorithm() == SigningAlgorithm.BTC_PSBT) {
            NetworkParameters params = detectParams(unsignedTransaction.metadata());
            String metadataJson = buildPsbtMetadata(psbtBytes, params, unsignedTransaction.metadata());
            return new SigningRequest(
                "BTC",
                unsignedTransaction.withdrawalId(),
                psbtBase64,
                CryptoEncoding.sha256Hex(psbtBytes),
                Base64.getEncoder().encodeToString(psbtBytes),
                custodyKey.keyAlias(),
                custodyKey.keyVersion(),
                custodyKey.algorithm(),
                metadataJson
            );
        }

        // Raw ECDSA custody mode (AWS KMS / HashiCorp Vault): compute BIP-143 SegWit v0 sighashes per input
        if (custodyKey.publicKeyHex() == null || custodyKey.publicKeyHex().isBlank()) {
            throw new WalletValidationException("BTC custody key with SECP256K1_ECDSA requires compressed 33-byte publicKeyHex");
        }
        NetworkParameters params = detectParams(unsignedTransaction.metadata());
        Bip174Psbt.ParsedPsbt parsed = Bip174Psbt.parse(psbtBytes, params);
        List<String> inputDigestsHex = new ArrayList<>();
        byte[] compressedPubKey = normalizeCompressedPubKey(custodyKey.publicKeyHex());
        byte[] pubKeyHash = org.bitcoinj.core.Utils.sha256hash160(compressedPubKey);
        Script p2wpkhScriptCode = ScriptBuilder.createP2PKHOutputScript(pubKeyHash);

        for (int i = 0; i < parsed.inputs().size(); i++) {
            Coin inputAmount = parsed.inputAmount(i, params);
            Sha256Hash sighash = parsed.tx().hashForWitnessSignature(i, p2wpkhScriptCode, inputAmount, Transaction.SigHash.ALL, false);
            inputDigestsHex.add(CryptoEncoding.hex(sighash.getBytes()));
        }
        if (inputDigestsHex.isEmpty()) {
            throw new WalletValidationException("BTC PSBT contains no inputs to sign");
        }
        byte[] firstDigest = CryptoEncoding.decodeHex(inputDigestsHex.get(0), "inputSighash");
        ObjectNode metaNode = objectMapper.createObjectNode();
        metaNode.put("format", "PSBT_BIP143_INPUTS");
        ArrayNode digestsArray = metaNode.putArray("inputDigestsHex");
        inputDigestsHex.forEach(digestsArray::add);

        return new SigningRequest(
            "BTC",
            unsignedTransaction.withdrawalId(),
            psbtBase64,
            inputDigestsHex.get(0),
            Base64.getEncoder().encodeToString(firstDigest),
            custodyKey.keyAlias(),
            custodyKey.keyVersion(),
            custodyKey.algorithm(),
            metaNode.toString()
        );
    }

    @Override
    public SignedTransactionDraft assemble(UnsignedTransaction unsignedTransaction, SigningResult signingResult, CustodyKey custodyKey) {
        if (custodyKey.algorithm() == SigningAlgorithm.BTC_PSBT) {
            String signedPayload = signingResult.signedPayload();
            if (signedPayload == null || signedPayload.isBlank()) {
                throw new WalletValidationException("custody provider did not return a signed BTC PSBT payload");
            }
            byte[] psbtBytes = Bip174Psbt.decodeBase64(signedPayload);
            NetworkParameters params = detectParams(unsignedTransaction.metadata());
            Bip174Psbt.ParsedPsbt signedPsbt = Bip174Psbt.parse(psbtBytes, params);
            Bip174Psbt.ParsedPsbt unsignedPsbt = Bip174Psbt.parse(Bip174Psbt.decodeBase64(unsignedTransaction.psbt()), params);
            verifyOutputsPreserved(unsignedPsbt.tx(), signedPsbt.tx());
            return new SignedTransactionDraft(
                "SIGNED_PSBT",
                Base64.getEncoder().encodeToString(psbtBytes),
                CryptoEncoding.sha256Hex(Bip174Psbt.decodeBase64(unsignedTransaction.psbt())),
                signingResult.signature(),
                custodyKey.algorithm()
            );
        }

        // Raw ECDSA signature injection into BIP-174 PSBT_IN_PARTIAL_SIG
        byte[] unsignedPsbtBytes = Bip174Psbt.decodeBase64(unsignedTransaction.psbt());
        NetworkParameters params = detectParams(unsignedTransaction.metadata());
        Bip174Psbt.ParsedPsbt parsed = Bip174Psbt.parse(unsignedPsbtBytes, params);
        byte[] compressedPubKey = normalizeCompressedPubKey(custodyKey.publicKeyHex());
        List<String> inputSignatures = parseMultiInputSignatures(signingResult.signature());
        if (inputSignatures.size() != parsed.inputs().size()) {
            throw new WalletValidationException(
                "Expected " + parsed.inputs().size() + " BTC input signatures but received " + inputSignatures.size()
            );
        }

        for (int i = 0; i < parsed.inputs().size(); i++) {
            byte[] derLowS = toCanonicalDerWithSigHashAll(CryptoEncoding.decodeSignature(inputSignatures.get(i)));
            byte[] partialSigKey = new byte[1 + compressedPubKey.length];
            partialSigKey[0] = 0x02; // PSBT_IN_PARTIAL_SIG
            System.arraycopy(compressedPubKey, 0, partialSigKey, 1, compressedPubKey.length);
            parsed.inputs().get(i).put(new Bip174Psbt.ByteKey(partialSigKey), derLowS);
        }

        byte[] updatedPsbt = Bip174Psbt.serialize(parsed);
        return new SignedTransactionDraft(
            "SIGNED_PSBT",
            Base64.getEncoder().encodeToString(updatedPsbt),
            CryptoEncoding.sha256Hex(unsignedPsbtBytes),
            signingResult.signature(),
            custodyKey.algorithm()
        );
    }

    private String buildPsbtMetadata(byte[] psbtBytes, NetworkParameters params, String unsignedMetadata) {
        try {
            Bip174Psbt.ParsedPsbt parsed = Bip174Psbt.parse(psbtBytes, params);
            ObjectNode meta = objectMapper.createObjectNode();
            meta.put("format", "PSBT");
            meta.put("networkParams", networkProfileName(params));
            ArrayNode derivations = meta.putArray("inputDerivations");
            for (int i = 0; i < parsed.inputs().size(); i++) {
                for (Map.Entry<Bip174Psbt.ByteKey, byte[]> entry : parsed.inputs().get(i).entrySet()) {
                    byte[] key = entry.getKey().bytes();
                    if (key.length > 1 && key[0] == 0x06) {
                        byte[] val = entry.getValue();
                        if (val.length >= 4 && (val.length - 4) % 4 == 0) {
                            ObjectNode item = derivations.addObject();
                            item.put("inputIndex", i);
                            item.put("pubkeyHex", CryptoEncoding.hex(Arrays.copyOfRange(key, 1, key.length)));
                            item.put("fingerprintHex", CryptoEncoding.hex(Arrays.copyOfRange(val, 0, 4)));
                            item.put("path", formatBip32Path(val));
                        }
                    }
                }
            }
            return meta.toString();
        } catch (RuntimeException ignored) {
            return unsignedMetadata != null && !unsignedMetadata.isBlank() ? unsignedMetadata : "{\"format\":\"PSBT\"}";
        }
    }

    private static String networkProfileName(NetworkParameters params) {
        if (params instanceof RegTestParams) {
            return "REGTEST";
        }
        if (params instanceof TestNet3Params) {
            return "TESTNET3";
        }
        return "MAINNET";
    }

    private static String formatBip32Path(byte[] value) {
        StringBuilder path = new StringBuilder("m");
        for (int offset = 4; offset + 4 <= value.length; offset += 4) {
            int child = ByteBuffer.wrap(value, offset, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            boolean hardened = (child & 0x80000000) != 0;
            long index = Integer.toUnsignedLong(child & 0x7fffffff);
            path.append('/').append(index);
            if (hardened) {
                path.append('\'');
            }
        }
        return path.toString();
    }

    private List<String> parseMultiInputSignatures(String signaturePayload) {
        String trimmed = signaturePayload == null ? "" : signaturePayload.trim();
        if (trimmed.startsWith("[")) {
            try {
                JsonNode array = objectMapper.readTree(trimmed);
                List<String> items = new ArrayList<>();
                array.forEach(node -> items.add(node.asText()));
                return items;
            } catch (Exception ex) {
                throw new WalletValidationException("Invalid BTC multi-input signature JSON: " + ex.getMessage());
            }
        }
        return List.of(trimmed);
    }

    private static void verifyOutputsPreserved(Transaction expected, Transaction actual) {
        if (expected.getOutputs().size() != actual.getOutputs().size()) {
            throw new WalletValidationException("Signed BTC PSBT altered transaction output count");
        }
        for (int i = 0; i < expected.getOutputs().size(); i++) {
            TransactionOutput exp = expected.getOutputs().get(i);
            TransactionOutput act = actual.getOutputs().get(i);
            if (!exp.getValue().equals(act.getValue()) || !Arrays.equals(exp.getScriptBytes(), act.getScriptBytes())) {
                throw new WalletValidationException("Signed BTC PSBT altered transaction output at index " + i);
            }
        }
    }

    private static byte[] toCanonicalDerWithSigHashAll(byte[] sigBytes) {
        BigInteger r;
        BigInteger s;
        if (sigBytes.length >= 8 && sigBytes[0] == 0x30) {
            try (ASN1InputStream asn1 = new ASN1InputStream(sigBytes)) {
                ASN1Sequence seq = (ASN1Sequence) asn1.readObject();
                r = ((ASN1Integer) seq.getObjectAt(0)).getPositiveValue();
                s = ((ASN1Integer) seq.getObjectAt(1)).getPositiveValue();
            } catch (Exception ex) {
                throw new WalletValidationException("Invalid BTC DER signature: " + ex.getMessage());
            }
        } else if (sigBytes.length == 64 || sigBytes.length == 65) {
            r = new BigInteger(1, Arrays.copyOfRange(sigBytes, 0, 32));
            s = new BigInteger(1, Arrays.copyOfRange(sigBytes, 32, 64));
        } else {
            throw new WalletValidationException("Unsupported BTC signature length: " + sigBytes.length);
        }
        if (s.compareTo(HALF_CURVE_ORDER) > 0) {
            s = SECP256K1_N.subtract(s);
        }
        byte[] der = new ECKey.ECDSASignature(r, s).encodeToDER();
        byte[] withHashType = Arrays.copyOf(der, der.length + 1);
        withHashType[der.length] = 0x01; // SIGHASH_ALL
        return withHashType;
    }

    private static byte[] normalizeCompressedPubKey(String hex) {
        byte[] raw = CryptoEncoding.decodeHex(hex, "publicKeyHex");
        if (raw.length == 33) {
            return raw;
        }
        if (raw.length == 65 && raw[0] == 0x04) {
            return ECKey.fromPublicOnly(raw).getPubKeyPoint().getEncoded(true);
        }
        throw new WalletValidationException("BTC publicKeyHex must be 33-byte compressed or 65-byte uncompressed");
    }

    private static NetworkParameters detectParams(String metadata) {
        if (metadata != null) {
            String lower = metadata.toLowerCase();
            if (lower.contains("regtest")) {
                return RegTestParams.get();
            }
            if (lower.contains("testnet") || lower.contains("signet")) {
                return TestNet3Params.get();
            }
        }
        return MainNetParams.get();
    }
}
