package com.helium.core.app.api;

import com.helium.core.wallet.application.CustodyProviderRouter;
import com.helium.core.wallet.application.SolAddressPoolService;
import com.helium.core.wallet.infrastructure.blockchain.HdAddressGenerator;
import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.CustodyKeyStatus;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import com.helium.core.wallet.infrastructure.CustodyKeyRepository;
import com.helium.core.wallet.infrastructure.DepositAddressPoolRepository;
import com.helium.core.wallet.infrastructure.HdWalletChainRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Refuses to start a production or staging process with safe local defaults or unprovisioned custody/RPCs.
 */
@Component
@Profile({"production", "staging"})
public class ProductionReadinessValidator implements ApplicationRunner {
    private static final List<String> SENSITIVE_PROPERTIES = List.of(
        "HELIUM_JWT_SECRET",
        "HELIUM_TOTP_ENCRYPTION_KEY",
        "HELIUM_API_KEY_PEPPER"
    );

    private static final Map<String, String> SHIPPED_DEFAULTS = Map.of(
        "helium.auth.jwt-secret", "local-development-jwt-secret-change-me-minimum-32-bytes",
        "helium.auth.totp-encryption-key", "local-totp-encryption-key-32bytes!!",
        "helium.api-keys.current-pepper", "local-development-api-key-pepper-change-me"
    );

    private static final Set<String> KNOWN_DEFAULT_VALUES = Set.copyOf(SHIPPED_DEFAULTS.values());

    private final Environment environment;
    private final BlockchainNetworkRepository networkRepository;
    private final HdWalletChainRepository hdWalletChainRepository;
    private final DepositAddressPoolRepository poolRepository;
    private final CustodyKeyRepository custodyKeyRepository;
    private final CustodyProviderRouter custodyProviderRouter;

    public ProductionReadinessValidator(Environment environment) {
        this(environment, null, null, null, null, null);
    }

    @Autowired
    public ProductionReadinessValidator(
        Environment environment,
        BlockchainNetworkRepository networkRepository,
        HdWalletChainRepository hdWalletChainRepository,
        DepositAddressPoolRepository poolRepository,
        CustodyKeyRepository custodyKeyRepository,
        CustodyProviderRouter custodyProviderRouter
    ) {
        this.environment = environment;
        this.networkRepository = networkRepository;
        this.hdWalletChainRepository = hdWalletChainRepository;
        this.poolRepository = poolRepository;
        this.custodyKeyRepository = custodyKeyRepository;
        this.custodyProviderRouter = custodyProviderRouter;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        Map<String, String> violations = new LinkedHashMap<>();
        for (String property : SENSITIVE_PROPERTIES) {
            requireSecret(property, violations);
        }
        SHIPPED_DEFAULTS.forEach((property, shippedDefault) -> {
            if (shippedDefault.equals(environment.getProperty(property))) {
                violations.put(property, "still uses the default shipped in application.yml");
            }
        });
        if (environment.getProperty("helium.wallet.custody.local-dev.enabled", Boolean.class, false)) {
            violations.put("helium.wallet.custody.local-dev.enabled", "local dev HD custody provider is forbidden in production/staging");
        }
        boolean stagingOnly = environment.acceptsProfiles(Profiles.of("staging"))
            && !environment.acceptsProfiles(Profiles.of("production"));
        if (stagingOnly) {
            failOn(violations, "Staging");
            return;
        }

        requireNonBlank("HELIUM_DB_PASSWORD", violations);
        requireNonBlank("HELIUM_REDIS_PASSWORD", violations);
        requireEnabled("HELIUM_WALLET_CHAIN_MONITOR_ENABLED", violations);
        requireEnabled("HELIUM_WALLET_BUILDER_WORKER_ENABLED", violations);
        requireEnabled("HELIUM_CUSTODY_SIGNING_WORKER_ENABLED", violations);
        requireEnabled("HELIUM_WALLET_BROADCAST_WORKER_ENABLED", violations);
        requireEnabled("HELIUM_WALLET_CONFIRMATION_WORKER_ENABLED", violations);
        requireEnabled("HELIUM_WALLET_STUCK_MONITOR_ENABLED", violations);
        requireEnabled("HELIUM_EMAIL_ENABLED", violations);
        requireNonLocalUrl("HELIUM_EMAIL_BASE_URL", violations);
        validateEmailTransportReadiness(violations);
        requireConfigured("HELIUM_BTC_RPC_NODES", violations);
        requireConfigured("HELIUM_ETH_RPC_NODES", violations);
        requireConfigured("HELIUM_SOL_RPC_NODES", violations);
        requireConfigured("HELIUM_SANCTIONS_BASE_URL", violations);
        requireSecret("HELIUM_SANCTIONS_API_TOKEN", violations);
        requireMinInt("helium.wallet.blockchain.consensus.minimum-healthy-providers", 2, violations);
        requireMinInt("helium.wallet.blockchain.consensus.minimum-agreement", 2, violations);
        validateCustodyEnvAddresses(violations);
        validateDatabaseChainAndCustodyReadiness(violations);

        failOn(violations, "Production");
    }

    private void validateCustodyEnvAddresses(Map<String, String> violations) {
        String ethFrom = environment.getProperty(
            "helium.wallet.custody.eth.from-address",
            environment.getProperty("HELIUM_ETH_CUSTODY_ADDRESS", "")
        );
        if (!ethFrom.isBlank()) {
            if (!HdAddressGenerator.isValidEvmAddress(ethFrom)) {
                violations.put("HELIUM_ETH_CUSTODY_ADDRESS", "must be a valid non-zero 0x EVM address (with valid EIP-55 checksum if mixed-case)");
            }
        } else {
            violations.put("HELIUM_ETH_CUSTODY_ADDRESS", "must be set for ETH/ERC-20 withdrawals");
        }
        String solPayer = environment.getProperty(
            "helium.wallet.custody.sol.fee-payer",
            environment.getProperty("HELIUM_SOL_FEE_PAYER", "")
        );
        if (solPayer.isBlank()) {
            violations.put("HELIUM_SOL_FEE_PAYER", "must be set for SOL/SPL withdrawals");
        } else {
            try {
                SolAddressPoolService.validateSolanaPublicKey(solPayer);
            } catch (RuntimeException ex) {
                violations.put("HELIUM_SOL_FEE_PAYER", "must decode to a valid 32-byte Base58 Ed25519 key");
            }
        }
    }

    private void validateDatabaseChainAndCustodyReadiness(Map<String, String> violations) {
        if (networkRepository == null) {
            return;
        }
        for (BlockchainNetwork network : networkRepository.findAll()) {
            if (network.depositEnabled()) {
                if ("SOL".equals(network.networkFamily())) {
                    if (poolRepository != null && poolRepository.countByNetworkCodeAndAllocatedUserIdIsNull(network.networkCode()) == 0
                        && poolRepository.countByNetworkCodeAndAllocatedUserIdIsNull("SOL") == 0) {
                        violations.put("wallet_deposit_address_pool." + network.networkCode(), "no pre-provisioned Ed25519 SOL deposit addresses available");
                    }
                } else if (hdWalletChainRepository != null
                    && hdWalletChainRepository.findByNetworkCode(network.networkFamily()).isEmpty()
                    && hdWalletChainRepository.findByNetworkCode(network.networkCode()).isEmpty()) {
                    violations.put("hd_wallet_chains." + network.networkCode(), "HD derivation xpub is not configured");
                }
            }
            if (network.withdrawalEnabled() && custodyKeyRepository != null) {
                CustodyKey activeKey = custodyKeyRepository.findByAssetCodeAndStatus(network.assetCode(), CustodyKeyStatus.ACTIVE)
                    .or(() -> custodyKeyRepository.findByAssetCodeAndStatus(network.networkFamily(), CustodyKeyStatus.ACTIVE))
                    .orElse(null);
                if (activeKey == null) {
                    violations.put("wallet_custody_keys." + network.networkCode(), "no ACTIVE custody key configured");
                } else if ("LOCAL_DEV_HD".equalsIgnoreCase(activeKey.provider())) {
                    violations.put("wallet_custody_keys." + network.networkCode(), "LOCAL_DEV_HD custody provider cannot be active in production");
                } else if (custodyProviderRouter != null) {
                    try {
                        custodyProviderRouter.requiredProvider(activeKey.provider());
                    } catch (RuntimeException ex) {
                        violations.put("custody_provider." + activeKey.provider(), ex.getMessage());
                    }
                }
            }
        }
    }

    private void validateEmailTransportReadiness(Map<String, String> violations) {
        if (!environment.getProperty("HELIUM_EMAIL_ENABLED", Boolean.class, false)) {
            return;
        }
        String provider = environment.getProperty("helium.email.provider",
            environment.getProperty("HELIUM_EMAIL_PROVIDER", "auto")).trim().toLowerCase();
        String resendKey = firstNonBlank(
            environment.getProperty("helium.email.resend.api-key"),
            environment.getProperty("HELIUM_EMAIL_RESEND_API_KEY"),
            environment.getProperty("RESEND_API_KEY")
        );
        String smtpHost = firstNonBlank(
            environment.getProperty("spring.mail.host"),
            environment.getProperty("HELIUM_SMTP_HOST")
        );

        switch (provider) {
            case "disabled" -> violations.put("HELIUM_EMAIL_PROVIDER", "cannot be 'disabled' when HELIUM_EMAIL_ENABLED=true");
            case "resend" -> {
                if (resendKey.isBlank()) {
                    violations.put("HELIUM_EMAIL_RESEND_API_KEY", "must be set when HELIUM_EMAIL_PROVIDER=resend");
                }
            }
            case "smtp" -> {
                if (smtpHost.isBlank()) {
                    violations.put("HELIUM_SMTP_HOST", "must be set when HELIUM_EMAIL_PROVIDER=smtp");
                }
            }
            case "auto" -> {
                if (resendKey.isBlank() && smtpHost.isBlank()) {
                    violations.put(
                        "HELIUM_EMAIL_PROVIDER",
                        "requires HELIUM_SMTP_HOST or HELIUM_EMAIL_RESEND_API_KEY when HELIUM_EMAIL_ENABLED=true"
                    );
                }
            }
            default -> violations.put("HELIUM_EMAIL_PROVIDER", "must be one of auto, smtp, resend, disabled");
        }
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate;
            }
        }
        return "";
    }

    private void requireMinInt(String property, int minimum, Map<String, String> violations) {
        int val = environment.getProperty(property, Integer.class, 1);
        if (val < minimum) {
            violations.put(property, "must be >= " + minimum + " in production");
        }
    }

    private void requireNonLocalUrl(String property, Map<String, String> violations) {
        String val = environment.getProperty(property, "");
        if (val.isBlank() || val.contains("localhost") || val.contains("127.0.0.1")) {
            violations.put(property, "must not point to localhost in production");
        }
    }

    private static void failOn(Map<String, String> violations, String environmentName) {
        if (!violations.isEmpty()) {
            throw new IllegalStateException(
                environmentName + " readiness validation failed: " + violations.entrySet().stream()
                    .map(entry -> entry.getKey() + " (" + entry.getValue() + ")")
                    .reduce((left, right) -> left + "; " + right)
                    .orElseThrow()
            );
        }
    }

    private void requireSecret(String property, Map<String, String> violations) {
        String value = environment.getProperty(property, "");
        if (value.isBlank() || value.length() < 32 || looksLikePlaceholder(value) || KNOWN_DEFAULT_VALUES.contains(value)) {
            violations.put(property, "must be a non-placeholder secret of at least 32 characters");
        }
    }

    private void requireConfigured(String property, Map<String, String> violations) {
        String value = environment.getProperty(property, "");
        if (value.isBlank() || looksLikePlaceholder(value)) {
            violations.put(property, "must be configured with a production endpoint");
        }
    }

    private void requireNonBlank(String property, Map<String, String> violations) {
        String value = environment.getProperty(property, "");
        if (value.isBlank()) {
            violations.put(property, "must be set (third-party credential)");
        }
    }

    private void requireEnabled(String property, Map<String, String> violations) {
        if (!environment.getProperty(property, Boolean.class, false)) {
            violations.put(property, "must be enabled for production");
        }
    }

    private static boolean looksLikePlaceholder(String value) {
        String normalized = value.trim().toLowerCase();
        return normalized.contains("change-me")
            || normalized.contains("local-development")
            || normalized.contains("placeholder")
            || normalized.equals("helium")
            || normalized.equals("admin");
    }
}
