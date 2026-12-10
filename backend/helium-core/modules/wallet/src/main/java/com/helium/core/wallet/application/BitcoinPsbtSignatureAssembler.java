package com.helium.core.wallet.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.UnsignedTransaction;
import com.helium.core.wallet.domain.WalletValidationException;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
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
    private static final byte[] PSBT_MAGIC = new byte[] { 0x70, 0x73, 0x62, 0x74, (byte) 0xff };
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
        byte[] psbtBytes = decodePsbtBytes(psbtBase64);
        if (custodyKey.algorithm() == SigningAlgorithm.BTC_PSBT) {
            return new SigningRequest(
                "BTC",
                unsignedTransaction.withdrawalId(),
                psbtBase64,
                CryptoEncoding.sha256Hex(psbtBytes),
                Base64.getEncoder().encodeToString(psbtBytes),
                custodyKey.keyAlias(),
                custodyKey.keyVersion(),
                custodyKey.algorithm(),
                "{\"format\":\"PSBT\"}"
            );
        }

        // Raw ECDSA custody mode (AWS KMS / HashiCorp Vault): compute BIP-143 SegWit v0 sighashes per input
        if (custodyKey.publicKeyHex() == null || custodyKey.publicKeyHex().isBlank()) {
            throw new WalletValidationException("BTC custody key with SECP256K1_ECDSA requires compressed 33-byte publicKeyHex");
        }
        NetworkParameters params = detectParams(unsignedTransaction.metadata());
        ParsedPsbt parsed = parsePsbt(psbtBytes, params);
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
            byte[] psbtBytes = decodePsbtBytes(signedPayload);
            NetworkParameters params = detectParams(unsignedTransaction.metadata());
            ParsedPsbt signedPsbt = parsePsbt(psbtBytes, params);
            ParsedPsbt unsignedPsbt = parsePsbt(decodePsbtBytes(unsignedTransaction.psbt()), params);
            verifyOutputsPreserved(unsignedPsbt.tx(), signedPsbt.tx());
            return new SignedTransactionDraft(
                "SIGNED_PSBT",
                Base64.getEncoder().encodeToString(psbtBytes),
                CryptoEncoding.sha256Hex(decodePsbtBytes(unsignedTransaction.psbt())),
                signingResult.signature(),
                custodyKey.algorithm()
            );
        }

        // Raw ECDSA signature injection into BIP-174 PSBT_IN_PARTIAL_SIG
        byte[] unsignedPsbtBytes = decodePsbtBytes(unsignedTransaction.psbt());
        NetworkParameters params = detectParams(unsignedTransaction.metadata());
        ParsedPsbt parsed = parsePsbt(unsignedPsbtBytes, params);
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
            parsed.inputs().get(i).put(new ByteKey(partialSigKey), derLowS);
        }

        byte[] updatedPsbt = serializePsbt(parsed);
        return new SignedTransactionDraft(
            "SIGNED_PSBT",
            Base64.getEncoder().encodeToString(updatedPsbt),
            CryptoEncoding.sha256Hex(unsignedPsbtBytes),
            signingResult.signature(),
            custodyKey.algorithm()
        );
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

    private static byte[] decodePsbtBytes(String base64) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException ex) {
            throw new WalletValidationException("Invalid BTC PSBT Base64: " + ex.getMessage());
        }
        if (bytes.length < 5) {
            throw new WalletValidationException("Invalid BTC PSBT length");
        }
        for (int i = 0; i < PSBT_MAGIC.length; i++) {
            if (bytes[i] != PSBT_MAGIC[i]) {
                throw new WalletValidationException("Invalid BTC PSBT magic header");
            }
        }
        return bytes;
    }

    private static ParsedPsbt parsePsbt(byte[] bytes, NetworkParameters params) {
        ByteReader reader = new ByteReader(bytes, PSBT_MAGIC.length);
        Map<ByteKey, byte[]> globals = reader.readMap();
        byte[] txBytes = globals.get(new ByteKey(new byte[] { 0x00 }));
        if (txBytes == null) {
            throw new WalletValidationException("PSBT global unsigned transaction (key 0x00) is missing");
        }
        Transaction tx = new Transaction(params, txBytes);
        List<Map<ByteKey, byte[]>> inputs = new ArrayList<>();
        for (int i = 0; i < tx.getInputs().size(); i++) {
            inputs.add(reader.readMap());
        }
        List<Map<ByteKey, byte[]>> outputs = new ArrayList<>();
        for (int i = 0; i < tx.getOutputs().size(); i++) {
            outputs.add(reader.readMap());
        }
        return new ParsedPsbt(tx, globals, inputs, outputs);
    }

    private static byte[] serializePsbt(ParsedPsbt parsed) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(PSBT_MAGIC);
        writeMap(out, parsed.globals());
        for (Map<ByteKey, byte[]> input : parsed.inputs()) {
            writeMap(out, input);
        }
        for (Map<ByteKey, byte[]> output : parsed.outputs()) {
            writeMap(out, output);
        }
        return out.toByteArray();
    }

    private static void writeMap(ByteArrayOutputStream out, Map<ByteKey, byte[]> map) {
        for (Map.Entry<ByteKey, byte[]> entry : map.entrySet()) {
            byte[] key = entry.getKey().bytes();
            writeCompactSize(out, key.length);
            out.writeBytes(key);
            byte[] val = entry.getValue();
            writeCompactSize(out, val.length);
            out.writeBytes(val);
        }
        out.write(0x00);
    }

    private static void writeCompactSize(ByteArrayOutputStream out, int size) {
        if (size < 0xfd) {
            out.write(size);
        } else if (size <= 0xffff) {
            out.write(0xfd);
            out.write(size & 0xff);
            out.write((size >>> 8) & 0xff);
        } else {
            out.write(0xfe);
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(size).array(), 0, 4);
        }
    }

    private record ParsedPsbt(
        Transaction tx,
        Map<ByteKey, byte[]> globals,
        List<Map<ByteKey, byte[]>> inputs,
        List<Map<ByteKey, byte[]>> outputs
    ) {
        Coin inputAmount(int index, NetworkParameters params) {
            Map<ByteKey, byte[]> input = inputs.get(index);
            byte[] witnessUtxo = input.get(new ByteKey(new byte[] { 0x01 }));
            if (witnessUtxo != null && witnessUtxo.length >= 8) {
                long satoshi = ByteBuffer.wrap(witnessUtxo, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
                return Coin.valueOf(satoshi);
            }
            byte[] nonWitnessUtxo = input.get(new ByteKey(new byte[] { 0x00 }));
            if (nonWitnessUtxo != null) {
                Transaction prevTx = new Transaction(params, nonWitnessUtxo);
                long vout = tx.getInput(index).getOutpoint().getIndex();
                return prevTx.getOutput((int) vout).getValue();
            }
            throw new WalletValidationException("PSBT input " + index + " is missing witness_utxo / non_witness_utxo");
        }
    }

    private record ByteKey(byte[] bytes) {
        @Override
        public boolean equals(Object o) {
            return o instanceof ByteKey other && Arrays.equals(bytes, other.bytes);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(bytes);
        }
    }

    private static final class ByteReader {
        private final byte[] data;
        private int pos;

        private ByteReader(byte[] data, int offset) {
            this.data = data;
            this.pos = offset;
        }

        private Map<ByteKey, byte[]> readMap() {
            Map<ByteKey, byte[]> map = new LinkedHashMap<>();
            while (pos < data.length) {
                int keyLen = readCompactSize();
                if (keyLen == 0) {
                    return map;
                }
                byte[] key = readBytes(keyLen);
                int valLen = readCompactSize();
                byte[] val = readBytes(valLen);
                map.put(new ByteKey(key), val);
            }
            throw new WalletValidationException("Unexpected EOF in PSBT map");
        }

        private int readCompactSize() {
            if (pos >= data.length) {
                throw new WalletValidationException("Unexpected EOF reading PSBT compactSize");
            }
            int first = data[pos++] & 0xff;
            if (first < 0xfd) {
                return first;
            }
            if (first == 0xfd) {
                byte[] b = readBytes(2);
                return (b[0] & 0xff) | ((b[1] & 0xff) << 8);
            }
            if (first == 0xfe) {
                byte[] b = readBytes(4);
                return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt();
            }
            throw new WalletValidationException("Unsupported PSBT 64-bit compactSize");
        }

        private byte[] readBytes(int len) {
            if (len < 0 || pos + len > data.length) {
                throw new WalletValidationException("Invalid PSBT entry length");
            }
            byte[] slice = Arrays.copyOfRange(data, pos, pos + len);
            pos += len;
            return slice;
        }
    }
}
