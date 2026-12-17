package com.helium.core.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.CustodyKeyStatus;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.UnsignedTransaction;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.infrastructure.CustodyKeyRepository;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.core.TransactionOutPoint;
import org.bitcoinj.crypto.DeterministicKey;
import org.bitcoinj.crypto.HDKeyDerivation;
import org.bitcoinj.params.TestNet3Params;
import org.bitcoinj.script.ScriptBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.web3j.crypto.ECKeyPair;
import org.web3j.crypto.Keys;
import org.web3j.crypto.SignedRawTransaction;
import org.web3j.crypto.TransactionDecoder;

class CustodySignersAndBootstrapTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void bootstrapInitialKeyAllowsFirstActiveKeyAndBlocksDuplicateWithoutGovernance() {
        CustodyKeyRepository keyRepo = mock(CustodyKeyRepository.class);
        WalletAuditService auditService = mock(WalletAuditService.class);
        KeyRotationService service = new KeyRotationService(keyRepo, auditService, Clock.fixed(NOW, ZoneOffset.UTC));

        when(keyRepo.findByAssetCodeAndStatus("ETH", CustodyKeyStatus.ACTIVE)).thenReturn(Optional.empty());
        when(keyRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        CustodyKey initial = service.bootstrapInitialKey(
            "ETH", "eth-hot", "v1", "REMOTE_SIGNER", SigningAlgorithm.SECP256K1_ECDSA, "04" + "11".repeat(64), "admin-1"
        );
        assertThat(initial.status()).isEqualTo(CustodyKeyStatus.ACTIVE);

        when(keyRepo.findByAssetCodeAndStatus("ETH", CustodyKeyStatus.ACTIVE)).thenReturn(Optional.of(initial));
        assertThatThrownBy(() -> service.bootstrapInitialKey(
            "ETH", "eth-hot-2", "v2", "REMOTE_SIGNER", SigningAlgorithm.SECP256K1_ECDSA, "04" + "22".repeat(64), "admin-1"
        ))
            .isInstanceOf(WalletValidationException.class)
            .hasMessageContaining("CUSTODY_KEY_ROTATION");
    }

    @Test
    void remoteHttpCustodyProviderChecksHealthAndSignsViaHttp() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/health", exchange -> {
            byte[] ok = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, ok.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(ok);
            }
        });
        server.createContext("/v1/sign", exchange -> {
            JsonNode req = mapper.readTree(exchange.getRequestBody());
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer secret-token");
            assertThat(req.path("keyAlias").asText()).isEqualTo("eth-hot/deposit/4");
            byte[] resp = "{\"signature\":\"0xdeadbeef\",\"signedPayload\":\"0xdeadbeef\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            RemoteHttpCustodyProvider provider = new RemoteHttpCustodyProvider(mapper, baseUrl, "secret-token");
            assertThat(provider.isHealthy()).isTrue();
            SigningResult result = provider.sign(new SigningRequest(
                "ETH", UUID.randomUUID(), "{}", "ab".repeat(32),
                Base64.getEncoder().encodeToString(new byte[32]),
                "eth-hot/deposit/4", "v1", SigningAlgorithm.SECP256K1_ECDSA, "{}"
            ));
            assertThat(result.custodyProvider()).isEqualTo("REMOTE_SIGNER");
            assertThat(result.signature()).isEqualTo("0xdeadbeef");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void localDevHdCustodyProviderSignsDerivedEthSweepAndBtcPsbtAndRejectsProduction() throws Exception {
        MockEnvironment prodEnv = new MockEnvironment().withProperty("spring.profiles.active", "production");
        prodEnv.setActiveProfiles("production");
        assertThatThrownBy(() -> new LocalDevHdCustodyProvider(
            prodEnv, new ObjectMapper(), "", "TESTNET3", "", "", ""
        )).isInstanceOf(IllegalStateException.class);

        MockEnvironment localEnv = new MockEnvironment();
        localEnv.setActiveProfiles("local");
        DeterministicKey ethMaster = HDKeyDerivation.createMasterPrivateKey("helium-dev-eth-001".getBytes(StandardCharsets.UTF_8));
        String ethXprv = ethMaster.serializePrivB58(org.bitcoinj.params.MainNetParams.get());
        DeterministicKey btcMaster = HDKeyDerivation.createMasterPrivateKey("helium-dev-btc-001".getBytes(StandardCharsets.UTF_8));
        String btcTprv = btcMaster.serializePrivB58(TestNet3Params.get());

        LocalDevHdCustodyProvider provider = new LocalDevHdCustodyProvider(
            localEnv, new ObjectMapper(), btcTprv, "TESTNET3", ethXprv, "", "", 10
        );
        assertThat(provider.isHealthy()).isTrue();

        // 1. ETH derived deposit sweep (/deposit/2)
        DeterministicKey child2 = HDKeyDerivation.deriveChildKey(ethMaster, 2);
        String child2Addr = Keys.toChecksumAddress("0x" + Keys.getAddress(ECKeyPair.create(child2.getPrivKey())));
        String ethPayload = "{"
            + "\"type\":\"EIP-1559\",\"chainId\":\"11155111\",\"nonce\":\"0\",\"gasLimit\":\"21000\","
            + "\"maxFeePerGas\":\"2000000000\",\"maxPriorityFeePerGas\":\"1000000000\","
            + "\"from\":\"" + child2Addr + "\",\"to\":\"0x52908400098527886E0F7030069857D2E4169EE7\","
            + "\"value\":\"10000000000000000\",\"data\":\"0x\""
            + "}";
        UnsignedTransaction unsignedEth = UnsignedTransaction.built(
            UUID.randomUUID(), "ETH", "ETH", "EIP1559_JSON", "eth-eip1559-v2",
            ethPayload, null, 0L, null, BigDecimal.ZERO, "{}", NOW
        );
        CustodyKey ethKey = CustodyKey.register("ETH", "dev-eth/deposit/2", "v1", "LOCAL_DEV_HD", SigningAlgorithm.SECP256K1_ECDSA, null, CustodyKeyStatus.ACTIVE, NOW);
        EthereumEip1559SignatureAssembler ethAssembler = new EthereumEip1559SignatureAssembler(new ObjectMapper());
        SigningRequest ethReq = ethAssembler.prepare(unsignedEth, ethKey);
        SigningResult ethSig = provider.sign(ethReq);
        SignedTransactionDraft ethDraft = ethAssembler.assemble(unsignedEth, ethSig, ethKey);
        SignedRawTransaction decodedEth = (SignedRawTransaction) TransactionDecoder.decode(ethDraft.serializedPayload());
        assertThat(Keys.toChecksumAddress(decodedEth.getFrom())).isEqualTo(child2Addr);

        // 2. BTC PSBT multi-index P2WPKH signing (derived child index 3)
        DeterministicKey btcChild3 = HDKeyDerivation.deriveChildKey(btcMaster, 3);
        byte[] pub3 = btcChild3.getPubKey();
        byte[] hash160 = org.bitcoinj.core.Utils.sha256hash160(pub3);
        var p2wpkh = ScriptBuilder.createP2WPKHOutputScript(hash160);
        Transaction btcTx = new Transaction(TestNet3Params.get());
        btcTx.addInput(new TransactionInput(TestNet3Params.get(), btcTx, new byte[0],
            new TransactionOutPoint(TestNet3Params.get(), 0L, Sha256Hash.twiceOf("utxo-3".getBytes(StandardCharsets.UTF_8)))));
        btcTx.addOutput(Coin.valueOf(50_000L), p2wpkh);

        ByteArrayOutputStream psbt = new ByteArrayOutputStream();
        psbt.write(Bip174Psbt.PSBT_MAGIC);
        writeKv(psbt, new byte[] { 0x00 }, btcTx.bitcoinSerialize());
        psbt.write(0x00);

        ByteArrayOutputStream witnessUtxo = new ByteArrayOutputStream();
        witnessUtxo.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(60_000L).array());
        byte[] scriptBytes = p2wpkh.getProgram();
        witnessUtxo.write(scriptBytes.length);
        witnessUtxo.write(scriptBytes);
        writeKv(psbt, new byte[] { 0x01 }, witnessUtxo.toByteArray());
        // Include BIP32 derivation (0x06 || pubkey -> 4-byte fpr + m/84'/1'/0'/0/3)
        byte[] derivKey = new byte[1 + pub3.length];
        derivKey[0] = 0x06;
        System.arraycopy(pub3, 0, derivKey, 1, pub3.length);
        ByteBuffer derivVal = ByteBuffer.allocate(4 + 5 * 4).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x11223344)
            .putInt(84 | 0x80000000)
            .putInt(1 | 0x80000000)
            .putInt(0x80000000)
            .putInt(0)
            .putInt(3);
        writeKv(psbt, derivKey, derivVal.array());
        psbt.write(0x00);
        psbt.write(0x00);

        String psbtBase64 = Base64.getEncoder().encodeToString(psbt.toByteArray());
        UnsignedTransaction unsignedBtc = UnsignedTransaction.built(
            UUID.randomUUID(), "BTC", "BTC", "PSBT", "btc-psbt-v2",
            psbtBase64, psbtBase64, null, null, new BigDecimal("0.0001"), "{\"networkParams\":\"TESTNET3\"}", NOW
        );
        CustodyKey btcKey = CustodyKey.register("BTC", "dev-btc", "v1", "LOCAL_DEV_HD", SigningAlgorithm.BTC_PSBT, null, CustodyKeyStatus.ACTIVE, NOW);
        BitcoinPsbtSignatureAssembler btcAssembler = new BitcoinPsbtSignatureAssembler(new ObjectMapper());
        SigningRequest btcReq = btcAssembler.prepare(unsignedBtc, btcKey);
        assertThat(btcReq.metadata()).contains("m/84'/1'/0'/0/3");
        SigningResult btcSig = provider.sign(btcReq);
        SignedTransactionDraft btcDraft = btcAssembler.assemble(unsignedBtc, btcSig, btcKey);
        byte[] signedPsbtBytes = Base64.getDecoder().decode(btcDraft.serializedPayload());
        assertThat(HexFormat.of().formatHex(signedPsbtBytes)).contains("2202" + HexFormat.of().formatHex(pub3));
    }

    private static void writeKv(ByteArrayOutputStream out, byte[] key, byte[] value) throws Exception {
        out.write(key.length);
        out.write(key);
        out.write(value.length);
        out.write(value);
    }
}
