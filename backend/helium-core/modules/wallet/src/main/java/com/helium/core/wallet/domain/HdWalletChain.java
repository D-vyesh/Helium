package com.helium.core.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.UUID;

@Entity
@Table(name = "hd_wallet_chains")
public class HdWalletChain {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "network_code", nullable = false, updatable = false, length = 40)
    private String networkCode;

    @Column(name = "xpub", nullable = false, updatable = false, length = 255)
    private String xpub;

    @Column(name = "derivation_path", nullable = false, updatable = false, length = 255)
    private String derivationPath;

    @Column(name = "current_index", nullable = false)
    private int currentIndex;

    @Column(name = "derivation_scheme", nullable = false, length = 40)
    private String derivationScheme;

    @Column(name = "btc_network_params", nullable = false, length = 20)
    private String btcNetworkParams;

    @Column(name = "watch_wallet_name", length = 80)
    private String watchWalletName;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected HdWalletChain() {}

    public HdWalletChain(String networkCode, String xpub, String derivationPath) {
        this(
            networkCode,
            xpub,
            derivationPath,
            networkCode != null && networkCode.toUpperCase().startsWith("ETH") ? "BIP44_EVM"
                : networkCode != null && networkCode.toUpperCase().startsWith("SOL") ? "SLIP10_ED25519"
                : "BIP84_P2WPKH",
            "MAINNET",
            null
        );
    }

    public HdWalletChain(
        String networkCode,
        String xpub,
        String derivationPath,
        String derivationScheme,
        String btcNetworkParams,
        String watchWalletName
    ) {
        this.id = UUID.randomUUID();
        this.networkCode = BlockchainNetwork.normalizeNetworkCode(networkCode);
        this.xpub = BlockchainNetwork.requireText(xpub, "xpub", 255);
        this.derivationPath = BlockchainNetwork.requireText(derivationPath, "derivationPath", 255);
        this.derivationScheme = BlockchainNetwork.requireText(derivationScheme, "derivationScheme", 40);
        this.btcNetworkParams = btcNetworkParams == null || btcNetworkParams.isBlank() ? "MAINNET" : btcNetworkParams.trim().toUpperCase();
        this.watchWalletName = watchWalletName == null || watchWalletName.isBlank() ? null : watchWalletName.trim();
        this.currentIndex = 0;
    }

    public int allocateNextIndex() {
        return currentIndex++;
    }

    public void restoreCurrentIndex(int index) {
        if (index < 0) {
            throw new WalletValidationException("currentIndex must be non-negative");
        }
        this.currentIndex = index;
    }

    public UUID id() { return id; }
    public String networkCode() { return networkCode; }
    public String xpub() { return xpub; }
    public String derivationPath() { return derivationPath; }
    public int currentIndex() { return currentIndex; }
    public String derivationScheme() { return derivationScheme; }
    public String btcNetworkParams() { return btcNetworkParams; }
    public String watchWalletName() { return watchWalletName; }
}
