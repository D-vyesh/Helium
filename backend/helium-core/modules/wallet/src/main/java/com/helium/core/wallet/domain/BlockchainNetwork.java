package com.helium.core.wallet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

@Entity
@Table(name = "wallet_blockchain_networks")
public class BlockchainNetwork {
    @Id
    @Column(name = "network_code", nullable = false, updatable = false, length = 40)
    private String networkCode;

    @Column(name = "asset_code", nullable = false, updatable = false, length = 32)
    private String assetCode;

    @Column(name = "display_name", nullable = false, length = 120)
    private String displayName;

    @Column(name = "required_confirmations", nullable = false)
    private int requiredConfirmations;

    @Column(name = "deposit_enabled", nullable = false)
    private boolean depositEnabled;

    @Column(name = "withdrawal_enabled", nullable = false)
    private boolean withdrawalEnabled;

    @Column(name = "minimum_withdrawal", nullable = false, precision = 38, scale = 18)
    private BigDecimal minimumWithdrawal;

    @Column(name = "withdrawal_fee", nullable = false, precision = 38, scale = 18)
    private BigDecimal withdrawalFee;

    @Column(name = "network_family", nullable = false, length = 20)
    private String networkFamily;

    @Column(name = "expected_chain_id", length = 128)
    private String expectedChainId;

    @Column(name = "token_contract_address", length = 160)
    private String tokenContractAddress;

    @Column(name = "token_decimals")
    private Integer tokenDecimals;

    @Column(name = "sweep_enabled", nullable = false)
    private boolean sweepEnabled;

    @Column(name = "min_sweep_amount", nullable = false, precision = 38, scale = 18)
    private BigDecimal minSweepAmount;

    @Column(name = "explorer_tx_url_template", length = 255)
    private String explorerTxUrlTemplate;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected BlockchainNetwork() {
    }

    private BlockchainNetwork(
        String networkCode,
        String assetCode,
        String displayName,
        int requiredConfirmations,
        boolean depositEnabled,
        boolean withdrawalEnabled,
        BigDecimal minimumWithdrawal,
        BigDecimal withdrawalFee,
        Instant now
    ) {
        this.networkCode = normalizeNetworkCode(networkCode);
        this.assetCode = Asset.normalizeCode(assetCode);
        this.displayName = requireText(displayName, "displayName", 120);
        if (requiredConfirmations <= 0) {
            throw new WalletValidationException("required confirmations must be positive");
        }
        this.requiredConfirmations = requiredConfirmations;
        this.depositEnabled = depositEnabled;
        this.withdrawalEnabled = withdrawalEnabled;
        this.minimumWithdrawal = requireNonNegative(minimumWithdrawal, "minimumWithdrawal");
        this.withdrawalFee = requireNonNegative(withdrawalFee, "withdrawalFee");
        this.networkFamily = inferFamily(this.networkCode, this.assetCode);
        this.sweepEnabled = false;
        this.minSweepAmount = BigDecimal.ZERO;
        this.createdAt = Objects.requireNonNull(now, "now");
        this.updatedAt = now;
    }

    private static String inferFamily(String networkCode, String assetCode) {
        if (networkCode.startsWith("BTC")) {
            return "BTC";
        }
        if (networkCode.startsWith("ETH") || networkCode.contains("ERC20")) {
            return "ETH";
        }
        if (networkCode.startsWith("SOL") || networkCode.contains("SPL")) {
            return "SOL";
        }
        return assetCode;
    }

    public static BlockchainNetwork register(
        String networkCode,
        String assetCode,
        String displayName,
        int requiredConfirmations,
        boolean depositEnabled,
        boolean withdrawalEnabled,
        BigDecimal minimumWithdrawal,
        BigDecimal withdrawalFee,
        Instant now
    ) {
        return new BlockchainNetwork(
            networkCode,
            assetCode,
            displayName,
            requiredConfirmations,
            depositEnabled,
            withdrawalEnabled,
            minimumWithdrawal,
            withdrawalFee,
            now
        );
    }

    public String networkCode() {
        return networkCode;
    }

    public String assetCode() {
        return assetCode;
    }

    public int requiredConfirmations() {
        return requiredConfirmations;
    }

    public boolean depositEnabled() {
        return depositEnabled;
    }

    public boolean withdrawalEnabled() {
        return withdrawalEnabled;
    }

    public BigDecimal minimumWithdrawal() {
        return minimumWithdrawal;
    }

    public BigDecimal withdrawalFee() {
        return withdrawalFee;
    }

    public String displayName() {
        return displayName;
    }

    public String networkFamily() {
        return networkFamily;
    }

    public String expectedChainId() {
        return expectedChainId;
    }

    public String tokenContractAddress() {
        return tokenContractAddress;
    }

    public Integer tokenDecimals() {
        return tokenDecimals;
    }

    public boolean sweepEnabled() {
        return sweepEnabled;
    }

    public BigDecimal minSweepAmount() {
        return minSweepAmount;
    }

    public String explorerTxUrlTemplate() {
        return explorerTxUrlTemplate;
    }

    public boolean isToken() {
        return tokenContractAddress != null && !tokenContractAddress.isBlank();
    }

    public void updateConfiguration(
        String expectedChainId,
        String tokenContractAddress,
        Integer tokenDecimals,
        boolean depositEnabled,
        boolean withdrawalEnabled,
        boolean sweepEnabled,
        BigDecimal minSweepAmount,
        BigDecimal withdrawalFee,
        String explorerTxUrlTemplate,
        Instant now
    ) {
        this.expectedChainId = expectedChainId == null || expectedChainId.isBlank() ? null : expectedChainId.trim();
        this.tokenContractAddress = tokenContractAddress == null || tokenContractAddress.isBlank() ? null : tokenContractAddress.trim();
        this.tokenDecimals = tokenDecimals;
        this.depositEnabled = depositEnabled;
        this.withdrawalEnabled = withdrawalEnabled;
        this.sweepEnabled = sweepEnabled;
        this.minSweepAmount = minSweepAmount == null ? BigDecimal.ZERO : requireNonNegative(minSweepAmount, "minSweepAmount");
        if (withdrawalFee != null) {
            this.withdrawalFee = requireNonNegative(withdrawalFee, "withdrawalFee");
        }
        this.explorerTxUrlTemplate = explorerTxUrlTemplate == null || explorerTxUrlTemplate.isBlank() ? null : explorerTxUrlTemplate.trim();
        this.updatedAt = Objects.requireNonNull(now, "now");
    }

    public static String normalizeNetworkCode(String value) {
        String code = requireText(value, "networkCode", 40).toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9_-]{2,40}")) {
            throw new WalletValidationException("network code is invalid");
        }
        return code;
    }

    public static BigDecimal requirePositive(BigDecimal value, String field) {
        BigDecimal amount = Objects.requireNonNull(value, field).stripTrailingZeros();
        if (amount.signum() <= 0) {
            throw new WalletValidationException(field + " must be positive");
        }
        return amount;
    }

    public static BigDecimal requireNonNegative(BigDecimal value, String field) {
        BigDecimal amount = Objects.requireNonNull(value, field).stripTrailingZeros();
        if (amount.signum() < 0) {
            throw new WalletValidationException(field + " cannot be negative");
        }
        return amount;
    }

    public static String requireText(String value, String field, int maximumLength) {
        String text = Objects.requireNonNull(value, field).trim();
        if (text.isBlank()) {
            throw new WalletValidationException(field + " is required");
        }
        if (text.length() > maximumLength) {
            throw new WalletValidationException(field + " is too long");
        }
        return text;
    }
}
