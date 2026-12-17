package com.helium.core.app.api;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;

class ProductionReadinessValidatorTest {

    @Test
    void rejectsDefaultOrMissingProductionConfiguration() {
        ProductionReadinessValidator validator = new ProductionReadinessValidator(new MockEnvironment());

        assertThatThrownBy(() -> validator.run(new DefaultApplicationArguments(new String[0])))
            .hasMessageContaining("HELIUM_JWT_SECRET")
            .hasMessageContaining("HELIUM_WALLET_CHAIN_MONITOR_ENABLED")
            .hasMessageContaining("HELIUM_BTC_RPC_NODES");
    }

    @Test
    void acceptsCompleteNonPlaceholderProductionConfiguration() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("HELIUM_JWT_SECRET", "a-secure-production-jwt-secret-that-is-long-enough")
            .withProperty("HELIUM_TOTP_ENCRYPTION_KEY", "a-secure-production-totp-key-that-is-long-enough")
            .withProperty("HELIUM_API_KEY_PEPPER", "a-secure-production-api-pepper-that-is-long-enough")
            .withProperty("HELIUM_DB_PASSWORD", "a-secure-production-database-password-that-is-long-enough")
            .withProperty("HELIUM_REDIS_PASSWORD", "a-secure-production-redis-password-that-is-long-enough")
            .withProperty("HELIUM_WALLET_CHAIN_MONITOR_ENABLED", "true")
            .withProperty("HELIUM_WALLET_BUILDER_WORKER_ENABLED", "true")
            .withProperty("HELIUM_CUSTODY_SIGNING_WORKER_ENABLED", "true")
            .withProperty("HELIUM_WALLET_BROADCAST_WORKER_ENABLED", "true")
            .withProperty("HELIUM_WALLET_CONFIRMATION_WORKER_ENABLED", "true")
            .withProperty("HELIUM_WALLET_STUCK_MONITOR_ENABLED", "true")
            .withProperty("HELIUM_EMAIL_ENABLED", "true")
            .withProperty("HELIUM_EMAIL_BASE_URL", "https://helium.divyesh.site")
            .withProperty("HELIUM_SMTP_HOST", "smtp.gmail.com")
            .withProperty("HELIUM_BTC_RPC_NODES", "https://btc-primary.example,https://btc-secondary.example")
            .withProperty("HELIUM_ETH_RPC_NODES", "https://eth-primary.example,https://eth-secondary.example")
            .withProperty("HELIUM_SOL_RPC_NODES", "https://sol-primary.example,https://sol-secondary.example")
            .withProperty("HELIUM_SANCTIONS_BASE_URL", "https://sanctions.example")
            .withProperty("HELIUM_SANCTIONS_API_TOKEN", "a-secure-sanctions-api-token-that-is-long-enough")
            .withProperty("HELIUM_ETH_CUSTODY_ADDRESS", "0x52908400098527886E0F7030069857D2E4169EE7")
            .withProperty("HELIUM_SOL_FEE_PAYER", "4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU")
            .withProperty("helium.wallet.blockchain.consensus.minimum-healthy-providers", "2")
            .withProperty("helium.wallet.blockchain.consensus.minimum-agreement", "2");

        ProductionReadinessValidator validator = new ProductionReadinessValidator(environment);

        assertThatCode(() -> validator.run(new DefaultApplicationArguments(new String[0])))
            .doesNotThrowAnyException();
    }

    @Test
    void productionRejectsInvalidEthChecksumOrMissingSolFeePayerOrWeakConsensus() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("HELIUM_JWT_SECRET", "a-secure-production-jwt-secret-that-is-long-enough")
            .withProperty("HELIUM_TOTP_ENCRYPTION_KEY", "a-secure-production-totp-key-that-is-long-enough")
            .withProperty("HELIUM_API_KEY_PEPPER", "a-secure-production-api-pepper-that-is-long-enough")
            .withProperty("HELIUM_DB_PASSWORD", "a-secure-production-database-password-that-is-long-enough")
            .withProperty("HELIUM_REDIS_PASSWORD", "a-secure-production-redis-password-that-is-long-enough")
            .withProperty("HELIUM_WALLET_CHAIN_MONITOR_ENABLED", "true")
            .withProperty("HELIUM_WALLET_BUILDER_WORKER_ENABLED", "true")
            .withProperty("HELIUM_CUSTODY_SIGNING_WORKER_ENABLED", "true")
            .withProperty("HELIUM_WALLET_BROADCAST_WORKER_ENABLED", "true")
            .withProperty("HELIUM_WALLET_CONFIRMATION_WORKER_ENABLED", "true")
            .withProperty("HELIUM_BTC_RPC_NODES", "https://btc-primary.example")
            .withProperty("HELIUM_ETH_RPC_NODES", "https://eth-primary.example")
            .withProperty("HELIUM_SOL_RPC_NODES", "https://sol-primary.example")
            .withProperty("HELIUM_SANCTIONS_BASE_URL", "https://sanctions.example")
            .withProperty("HELIUM_SANCTIONS_API_TOKEN", "a-secure-sanctions-api-token-that-is-long-enough")
            .withProperty("HELIUM_ETH_CUSTODY_ADDRESS", "0x52908400098527886E0F7030069857D2E4169Ee7")
            .withProperty("HELIUM_SOL_FEE_PAYER", "not-valid-base58!")
            .withProperty("helium.wallet.blockchain.consensus.minimum-healthy-providers", "1")
            .withProperty("helium.wallet.blockchain.consensus.minimum-agreement", "1");

        assertThatThrownBy(() -> new ProductionReadinessValidator(environment).run(new DefaultApplicationArguments(new String[0])))
            .hasMessageContaining("HELIUM_ETH_CUSTODY_ADDRESS")
            .hasMessageContaining("HELIUM_SOL_FEE_PAYER")
            .hasMessageContaining("minimum-healthy-providers")
            .hasMessageContaining("minimum-agreement");
    }

    @Test
    void stagingNeedsRealSecretsButNotTheProductionIntegrations() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("HELIUM_JWT_SECRET", "a-secure-staging-jwt-secret-that-is-long-enough")
            .withProperty("HELIUM_TOTP_ENCRYPTION_KEY", "a-secure-staging-totp-key-that-is-long-enough")
            .withProperty("HELIUM_API_KEY_PEPPER", "a-secure-staging-api-pepper-that-is-long-enough");
        environment.setActiveProfiles("staging");

        assertThatCode(() -> new ProductionReadinessValidator(environment).run(new DefaultApplicationArguments(new String[0])))
            .doesNotThrowAnyException();
    }

    @Test
    void stagingRejectsTheShippedTotpKey() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("HELIUM_JWT_SECRET", "a-secure-staging-jwt-secret-that-is-long-enough")
            .withProperty("HELIUM_TOTP_ENCRYPTION_KEY", "local-totp-encryption-key-32bytes!!")
            .withProperty("HELIUM_API_KEY_PEPPER", "a-secure-staging-api-pepper-that-is-long-enough");
        environment.setActiveProfiles("staging");

        assertThatThrownBy(() -> new ProductionReadinessValidator(environment).run(new DefaultApplicationArguments(new String[0])))
            .hasMessageStartingWith("Staging readiness validation failed")
            .hasMessageContaining("HELIUM_TOTP_ENCRYPTION_KEY")
            .hasMessageNotContaining("HELIUM_BTC_RPC_NODES");
    }

    @Test
    void rejectsShippedDefaultsEvenWhenTheResolvedPropertyComesFromApplicationYml() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("HELIUM_JWT_SECRET", "a-secure-staging-jwt-secret-that-is-long-enough")
            .withProperty("HELIUM_TOTP_ENCRYPTION_KEY", "a-secure-staging-totp-key-that-is-long-enough")
            .withProperty("HELIUM_API_KEY_PEPPER", "a-secure-staging-api-pepper-that-is-long-enough")
            .withProperty("helium.auth.totp-encryption-key", "local-totp-encryption-key-32bytes!!");
        environment.setActiveProfiles("staging");

        assertThatThrownBy(() -> new ProductionReadinessValidator(environment).run(new DefaultApplicationArguments(new String[0])))
            .hasMessageContaining("helium.auth.totp-encryption-key");
    }

    @Test
    void productionRejectsTheShippedTotpKeyToo() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("HELIUM_TOTP_ENCRYPTION_KEY", "local-totp-encryption-key-32bytes!!");
        environment.setActiveProfiles("production");

        assertThatThrownBy(() -> new ProductionReadinessValidator(environment).run(new DefaultApplicationArguments(new String[0])))
            .hasMessageStartingWith("Production readiness validation failed")
            .hasMessageContaining("HELIUM_TOTP_ENCRYPTION_KEY")
            .hasMessageContaining("HELIUM_BTC_RPC_NODES");
    }

    @Test
    void productionRejectsEnabledEmailWithoutTransportCredentials() {
        MockEnvironment environment = baseValidProductionEnv()
            .withProperty("HELIUM_EMAIL_PROVIDER", "auto");

        assertThatThrownBy(() -> new ProductionReadinessValidator(environment).run(new DefaultApplicationArguments(new String[0])))
            .hasMessageContaining("HELIUM_EMAIL_PROVIDER");
    }

    @Test
    void productionRejectsExplicitResendWithoutApiKey() {
        MockEnvironment environment = baseValidProductionEnv()
            .withProperty("HELIUM_EMAIL_PROVIDER", "resend")
            .withProperty("HELIUM_SMTP_HOST", "smtp.gmail.com");

        assertThatThrownBy(() -> new ProductionReadinessValidator(environment).run(new DefaultApplicationArguments(new String[0])))
            .hasMessageContaining("HELIUM_EMAIL_RESEND_API_KEY");
    }

    @Test
    void productionAndStagingRejectLocalDevCustodyProviderFlag() {
        MockEnvironment environment = baseValidProductionEnv()
            .withProperty("HELIUM_SMTP_HOST", "smtp.gmail.com")
            .withProperty("helium.wallet.custody.local-dev.enabled", "true");

        assertThatThrownBy(() -> new ProductionReadinessValidator(environment).run(new DefaultApplicationArguments(new String[0])))
            .hasMessageContaining("helium.wallet.custody.local-dev.enabled");
    }

    private static MockEnvironment baseValidProductionEnv() {
        return new MockEnvironment()
            .withProperty("HELIUM_JWT_SECRET", "a-secure-production-jwt-secret-that-is-long-enough")
            .withProperty("HELIUM_TOTP_ENCRYPTION_KEY", "a-secure-production-totp-key-that-is-long-enough")
            .withProperty("HELIUM_API_KEY_PEPPER", "a-secure-production-api-pepper-that-is-long-enough")
            .withProperty("HELIUM_DB_PASSWORD", "a-secure-production-database-password-that-is-long-enough")
            .withProperty("HELIUM_REDIS_PASSWORD", "a-secure-production-redis-password-that-is-long-enough")
            .withProperty("HELIUM_WALLET_CHAIN_MONITOR_ENABLED", "true")
            .withProperty("HELIUM_WALLET_BUILDER_WORKER_ENABLED", "true")
            .withProperty("HELIUM_CUSTODY_SIGNING_WORKER_ENABLED", "true")
            .withProperty("HELIUM_WALLET_BROADCAST_WORKER_ENABLED", "true")
            .withProperty("HELIUM_WALLET_CONFIRMATION_WORKER_ENABLED", "true")
            .withProperty("HELIUM_WALLET_STUCK_MONITOR_ENABLED", "true")
            .withProperty("HELIUM_EMAIL_ENABLED", "true")
            .withProperty("HELIUM_EMAIL_BASE_URL", "https://helium.divyesh.site")
            .withProperty("HELIUM_BTC_RPC_NODES", "https://btc-primary.example,https://btc-secondary.example")
            .withProperty("HELIUM_ETH_RPC_NODES", "https://eth-primary.example,https://eth-secondary.example")
            .withProperty("HELIUM_SOL_RPC_NODES", "https://sol-primary.example,https://sol-secondary.example")
            .withProperty("HELIUM_SANCTIONS_BASE_URL", "https://sanctions.example")
            .withProperty("HELIUM_SANCTIONS_API_TOKEN", "a-secure-sanctions-api-token-that-is-long-enough")
            .withProperty("HELIUM_ETH_CUSTODY_ADDRESS", "0x52908400098527886E0F7030069857D2E4169EE7")
            .withProperty("HELIUM_SOL_FEE_PAYER", "4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU")
            .withProperty("helium.wallet.blockchain.consensus.minimum-healthy-providers", "2")
            .withProperty("helium.wallet.blockchain.consensus.minimum-agreement", "2");
    }
}
