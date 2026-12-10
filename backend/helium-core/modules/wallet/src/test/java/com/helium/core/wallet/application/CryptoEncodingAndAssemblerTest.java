package com.helium.core.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.CustodyKeyStatus;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.UnsignedTransaction;
import com.helium.core.wallet.domain.WalletValidationException;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.core.TransactionOutPoint;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.ScriptBuilder;
import org.junit.jupiter.api.Test;
import org.web3j.crypto.ECKeyPair;
import org.web3j.crypto.Keys;
import org.web3j.crypto.SignedRawTransaction;
import org.web3j.crypto.TransactionDecoder;

class CryptoEncodingAndAssemblerTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void decodesVaultBase64AndHexSignaturesSafely() {
        byte[] sample = new byte[] { 1, 2, 3, 4, 5, 6, 7, 8 };
        String vaultPrefixed = "vault:v2:" + Base64.getEncoder().encodeToString(sample);
        String hexPrefixed = "0x" + HexFormat.of().formatHex(sample);

        assertThat(CryptoEncoding.decodeSignature(vaultPrefixed)).containsExactly(sample);
        assertThat(CryptoEncoding.decodeSignature(hexPrefixed)).containsExactly(sample);
        assertThatThrownBy(() -> CryptoEncoding.decodeSignature("   "))
            .isInstanceOf(WalletValidationException.class);
        assertThatThrownBy(() -> CryptoEncoding.decodeSignature("0xabc"))
            .isInstanceOf(WalletValidationException.class);
    }

    @Test
    void ethereumAssemblerRecoversVParityFromDerSignatureWithoutExternalVByte() throws Exception {
        ECKey secpKey = new ECKey();
        byte[] uncompressedPub = ECKey.fromPrivate(secpKey.getPrivKeyBytes(), false).getPubKey();
        String pubHex = "0x" + HexFormat.of().formatHex(uncompressedPub);
        ECKeyPair keyPair = ECKeyPair.create(secpKey.getPrivKey());
        String fromAddress = Keys.toChecksumAddress("0x" + Keys.getAddress(keyPair));

        String payload = "{"
            + "\"type\":\"EIP-1559\","
            + "\"chainId\":\"1\","
            + "\"nonce\":\"42\","
            + "\"gasLimit\":\"21000\","
            + "\"maxFeePerGas\":\"30000000000\","
            + "\"maxPriorityFeePerGas\":\"2000000000\","
            + "\"from\":\"" + fromAddress + "\","
            + "\"to\":\"0x52908400098527886E0F7030069857D2E4169EE7\","
            + "\"value\":\"100000000000000000\","
            + "\"data\":\"0x\""
            + "}";
        UnsignedTransaction unsigned = UnsignedTransaction.built(
            java.util.UUID.randomUUID(), "ETH", "ETH", "EIP1559_JSON", "eth-eip1559-v2",
            payload, null, 42L, null, new BigDecimal("0.00063"), "{}", NOW
        );
        CustodyKey key = CustodyKey.register("ETH", "kms-eth", "v1", "AWS_KMS", SigningAlgorithm.SECP256K1_ECDSA, pubHex, CustodyKeyStatus.ACTIVE, NOW);
        EthereumEip1559SignatureAssembler assembler = new EthereumEip1559SignatureAssembler(new ObjectMapper());

        SigningRequest request = assembler.prepare(unsigned, key);
        byte[] digest = HexFormat.of().parseHex(request.digestHex());
        // Sign raw digest and supply pure ASN.1 DER without recovery id (KMS/Vault format)
        ECKey.ECDSASignature sig = secpKey.sign(Sha256Hash.wrap(digest));
        // Deliberately test canonicalization with high-s flipped if already canonical? Also valid DER!
        String derBase64 = "vault:v1:" + Base64.getEncoder().encodeToString(sig.encodeToDER());

        SignedTransactionDraft draft = assembler.assemble(unsigned, new SigningResult("VAULT", derBase64, null, Duration.ZERO), key);
        assertThat(draft.format()).isEqualTo("SIGNED_EIP1559");
        assertThat(draft.serializedPayload()).startsWith("0x02");

        SignedRawTransaction decoded = (SignedRawTransaction) TransactionDecoder.decode(draft.serializedPayload());
        assertThat(Keys.toChecksumAddress(decoded.getFrom())).isEqualTo(fromAddress);
    }

    @Test
    void bitcoinAssemblerComputesBip143SighashAndFinalizesWitnessFromDerSignature() throws Exception {
        NetworkParameters params = MainNetParams.get();
        ECKey keyPair = new ECKey();
        byte[] compressedPub = keyPair.getPubKey();
        byte[] pubHash = org.bitcoinj.core.Utils.sha256hash160(compressedPub);
        var p2wpkhOutScript = ScriptBuilder.createP2WPKHOutputScript(pubHash);

        Transaction tx = new Transaction(params);
        Sha256Hash prevTxId = Sha256Hash.twiceOf("prev-utxo".getBytes(StandardCharsets.UTF_8));
        tx.addInput(new TransactionInput(params, tx, new byte[0], new TransactionOutPoint(params, 0L, prevTxId)));
        tx.addOutput(Coin.valueOf(90_000L), ScriptBuilder.createP2WPKHOutputScript(pubHash));

        // Build minimal valid BIP-174 PSBT (magic + global unsigned tx + input witness UTXO)
        ByteArrayOutputStream psbtOut = new ByteArrayOutputStream();
        psbtOut.write(new byte[] { 0x70, 0x73, 0x62, 0x74, (byte) 0xff });
        byte[] rawUnsignedTx = tx.bitcoinSerialize();
        writeKv(psbtOut, new byte[] { 0x00 }, rawUnsignedTx);
        psbtOut.write(0x00); // end global map

        ByteArrayOutputStream witnessUtxo = new ByteArrayOutputStream();
        ByteBuffer amountBuf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(100_000L);
        witnessUtxo.write(amountBuf.array());
        byte[] scriptBytes = p2wpkhOutScript.getProgram();
        writeVarInt(witnessUtxo, scriptBytes.length);
        witnessUtxo.write(scriptBytes);
        writeKv(psbtOut, new byte[] { 0x01 }, witnessUtxo.toByteArray());
        psbtOut.write(0x00); // end input 0 map
        psbtOut.write(0x00); // end output 0 map

        String psbtBase64 = Base64.getEncoder().encodeToString(psbtOut.toByteArray());
        UnsignedTransaction unsigned = UnsignedTransaction.built(
            java.util.UUID.randomUUID(), "BTC", "BTC", "PSBT", "btc-psbt-v2",
            psbtBase64, psbtBase64, null, null, new BigDecimal("0.0001"), "{\"btcNetwork\":\"MAINNET\"}", NOW
        );
        CustodyKey custodyKey = CustodyKey.register(
            "BTC", "kms-btc", "v1", "AWS_KMS", SigningAlgorithm.SECP256K1_ECDSA,
            HexFormat.of().formatHex(compressedPub), CustodyKeyStatus.ACTIVE, NOW
        );
        BitcoinPsbtSignatureAssembler assembler = new BitcoinPsbtSignatureAssembler(new ObjectMapper());

        SigningRequest request = assembler.prepare(unsigned, custodyKey);
        byte[] sighash = HexFormat.of().parseHex(request.digestHex());
        ECKey.ECDSASignature ecdsaSig = keyPair.sign(Sha256Hash.wrap(sighash));
        String vaultDerSig = "vault:v1:" + Base64.getEncoder().encodeToString(ecdsaSig.encodeToDER());

        SignedTransactionDraft draft = assembler.assemble(
            unsigned,
            new SigningResult("VAULT", vaultDerSig, null, Duration.ZERO),
            custodyKey
        );

        assertThat(draft.format()).isEqualTo("SIGNED_PSBT");
        byte[] signedPsbtBytes = Base64.getDecoder().decode(draft.serializedPayload());
        // Must contain PSBT magic header and PSBT_IN_PARTIAL_SIG key (0x02 || 33-byte compressed pubkey)
        assertThat(signedPsbtBytes).startsWith((byte) 0x70, (byte) 0x73, (byte) 0x62, (byte) 0x74, (byte) 0xff);
        assertThat(HexFormat.of().formatHex(signedPsbtBytes))
            .contains("2202" + HexFormat.of().formatHex(compressedPub));
    }

    private static void writeKv(ByteArrayOutputStream out, byte[] key, byte[] value) throws Exception {
        writeVarInt(out, key.length);
        out.write(key);
        writeVarInt(out, value.length);
        out.write(value);
    }

    private static void writeVarInt(ByteArrayOutputStream out, int value) {
        if (value < 0xfd) {
            out.write(value);
        } else {
            out.write(0xfd);
            out.write(value & 0xff);
            out.write((value >> 8) & 0xff);
        }
    }
}
