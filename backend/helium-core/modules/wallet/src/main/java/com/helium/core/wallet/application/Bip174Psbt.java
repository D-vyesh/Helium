package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.WalletValidationException;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionOutput;

/** Shared BIP-174 PSBT binary decoder/encoder used by PSBT assemblers and custody signers. */
final class Bip174Psbt {
    static final byte[] PSBT_MAGIC = new byte[] { 0x70, 0x73, 0x62, 0x74, (byte) 0xff };

    private Bip174Psbt() {}

    static byte[] decodeBase64(String base64) {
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

    static ParsedPsbt parse(byte[] bytes, NetworkParameters params) {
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

    static byte[] serialize(ParsedPsbt parsed) {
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

    record WitnessUtxo(Coin amount, byte[] scriptBytes) {}

    record ParsedPsbt(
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

        WitnessUtxo witnessUtxo(int index, NetworkParameters params) {
            Map<ByteKey, byte[]> input = inputs.get(index);
            byte[] witnessUtxo = input.get(new ByteKey(new byte[] { 0x01 }));
            if (witnessUtxo != null && witnessUtxo.length >= 10) {
                long satoshi = ByteBuffer.wrap(witnessUtxo, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
                ByteReader scriptReader = new ByteReader(witnessUtxo, 8);
                int scriptLen = scriptReader.readCompactSize();
                byte[] scriptBytes = scriptReader.readBytes(scriptLen);
                return new WitnessUtxo(Coin.valueOf(satoshi), scriptBytes);
            }
            byte[] nonWitnessUtxo = input.get(new ByteKey(new byte[] { 0x00 }));
            if (nonWitnessUtxo != null) {
                Transaction prevTx = new Transaction(params, nonWitnessUtxo);
                long vout = tx.getInput(index).getOutpoint().getIndex();
                TransactionOutput out = prevTx.getOutput((int) vout);
                return new WitnessUtxo(out.getValue(), out.getScriptBytes());
            }
            throw new WalletValidationException("PSBT input " + index + " is missing witness_utxo / non_witness_utxo");
        }
    }

    record ByteKey(byte[] bytes) {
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
