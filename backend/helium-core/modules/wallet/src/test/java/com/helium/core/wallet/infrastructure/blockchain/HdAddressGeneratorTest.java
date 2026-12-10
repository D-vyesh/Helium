package com.helium.core.wallet.infrastructure.blockchain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.helium.core.wallet.application.SolAddressPoolService;
import com.helium.core.wallet.domain.WalletValidationException;
import java.nio.charset.StandardCharsets;
import org.bitcoinj.core.Address;
import org.bitcoinj.crypto.DeterministicKey;
import org.bitcoinj.crypto.HDKeyDerivation;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.params.RegTestParams;
import org.bitcoinj.params.TestNet3Params;
import org.junit.jupiter.api.Test;
import org.web3j.crypto.Keys;

class HdAddressGeneratorTest {
    private final HdAddressGenerator generator = new HdAddressGenerator();

    @Test
    void derivesDistinctValidEip55EthereumAddresses() {
        DeterministicKey master = HDKeyDerivation.createMasterPrivateKey("helium-test-eth-seed-001".getBytes(StandardCharsets.UTF_8));
        String xpub = master.serializePubB58(MainNetParams.get());

        String addr0 = generator.deriveAddress("ETH", xpub, 0, "MAINNET");
        String addr1 = generator.deriveAddress("ETH", xpub, 1, "MAINNET");
        String addr20 = generator.deriveAddress("USDT_ERC20", xpub, 0, "MAINNET");

        assertThat(addr0).startsWith("0x").hasSize(42);
        assertThat(Keys.toChecksumAddress(addr0)).isEqualTo(addr0);
        assertThat(addr1).isNotEqualTo(addr0);
        assertThat(addr20).isEqualTo(addr0);
        assertThat(HdAddressGenerator.isValidEvmAddress(addr0)).isTrue();
    }

    @Test
    void derivesValidBech32AddressesAcrossBitcoinNetworkProfiles() {
        DeterministicKey master = HDKeyDerivation.createMasterPrivateKey("helium-test-btc-seed-001".getBytes(StandardCharsets.UTF_8));
        String mainnetXpub = master.serializePubB58(MainNetParams.get());
        String testnetTpub = master.serializePubB58(TestNet3Params.get());

        String mainAddr = generator.deriveAddress("BTC", mainnetXpub, 3, "MAINNET");
        String testAddr = generator.deriveAddress("BTC", testnetTpub, 3, "TESTNET3");
        String regAddr = generator.deriveAddress("BTC", testnetTpub, 3, "REGTEST");

        assertThat(mainAddr).startsWith("bc1q");
        assertThat(Address.fromString(MainNetParams.get(), mainAddr).toString()).isEqualTo(mainAddr);
        assertThat(testAddr).startsWith("tb1q");
        assertThat(Address.fromString(TestNet3Params.get(), testAddr).toString()).isEqualTo(testAddr);
        assertThat(regAddr).startsWith("bcrt1q");
        assertThat(Address.fromString(RegTestParams.get(), regAddr).toString()).isEqualTo(regAddr);
    }

    @Test
    void rejectsSolanaPublicXpubDerivationAndValidatesPoolKeys() {
        DeterministicKey master = HDKeyDerivation.createMasterPrivateKey("helium-test-sol-seed-001".getBytes(StandardCharsets.UTF_8));
        String xpub = master.serializePubB58(MainNetParams.get());

        assertThatThrownBy(() -> generator.deriveAddress("SOL", xpub, 0, "MAINNET"))
            .isInstanceOf(UnsupportedOperationException.class);

        assertThatCode(() -> SolAddressPoolService.validateSolanaPublicKey("4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU"))
            .doesNotThrowAnyException();
        assertThatThrownBy(() -> SolAddressPoolService.validateSolanaPublicKey("not-base58!"))
            .isInstanceOf(WalletValidationException.class);
        assertThatThrownBy(() -> SolAddressPoolService.validateSolanaPublicKey("2g"))
            .isInstanceOf(WalletValidationException.class);
    }
}
