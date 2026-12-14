package com.helium.core.wallet.infrastructure;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Spring Data binds named query parameters (":networkCode") to repository method
 * arguments by their compiled names. Those names are only kept when javac runs
 * with "-parameters"; without it, deposit-address creation fails at runtime with
 * "For queries with named parameters you need to provide names for method parameters".
 */
class RepositoryQueryParameterNamesTest {

    @Test
    void hdWalletChainLookupKeepsParameterName() throws NoSuchMethodException {
        assertNamesPresent(HdWalletChainRepository.class.getMethod("findByNetworkCodeForUpdate", String.class));
    }

    @Test
    void addressPoolClaimKeepsParameterName() throws NoSuchMethodException {
        assertNamesPresent(DepositAddressPoolRepository.class.getMethod("claimNextAvailable", String.class));
    }

    @Test
    void ethNonceLookupKeepsParameterNames() throws NoSuchMethodException {
        assertNamesPresent(EthNonceLeaseRepository.class.getMethod("findMaxActiveNonce", String.class, long.class));
    }

    @Test
    void signedTransactionLookupKeepsParameterName() throws NoSuchMethodException {
        assertNamesPresent(SignedTransactionRepository.class.getMethod("findByWithdrawalId", UUID.class));
    }

    private static void assertNamesPresent(Method method) {
        for (Parameter parameter : method.getParameters()) {
            assertTrue(
                parameter.isNamePresent(),
                () -> method.getDeclaringClass().getSimpleName() + "." + method.getName()
                    + " lost its parameter names; compile with -parameters"
            );
        }
    }
}
