package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.SolDurableNonce;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.domain.Withdrawal;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import com.helium.core.wallet.infrastructure.SolDurableNonceRepository;
import com.helium.core.wallet.infrastructure.blockchain.SolanaRpcClient;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Compiles unsigned Solana v0 transfers (native SOL + SPL tokens) with accurate ComputeBudget and optional Durable Nonces. */
@Component
public class SolanaTransactionBuilder implements UnsignedTransactionBuilder {
    private static final BigDecimal LAMPORTS_PER_SOL = new BigDecimal("1000000000");
    private static final int NATIVE_COMPUTE_UNIT_LIMIT = 1_000;
    private static final int SPL_COMPUTE_UNIT_LIMIT = 65_000;
    private static final String SYSTEM_PROGRAM = "11111111111111111111111111111111";
    private static final String COMPUTE_BUDGET_PROGRAM = "ComputeBudget111111111111111111111111111111";
    private static final String SPL_TOKEN_PROGRAM = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA";
    private static final String ASSOCIATED_TOKEN_PROGRAM = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL";
    private static final String RECENT_BLOCKHASHES_SYSVAR = "SysvarRecentB1ockHashes11111111111111111111";

    private static final BigInteger ED25519_P = BigInteger.TWO.pow(255).subtract(BigInteger.valueOf(19));
    private static final BigInteger ED25519_D = new BigInteger("-121665")
        .multiply(new BigInteger("121666").modInverse(ED25519_P))
        .mod(ED25519_P);

    private final SolanaRpcClient solanaRpcClient;
    private final BlockchainNetworkRepository networkRepository;
    private final SolDurableNonceRepository durableNonceRepository;
    private final Clock clock;
    private final String feePayer;
    private final long maxPriorityFeeMicroLamports;

    public SolanaTransactionBuilder(
        SolanaRpcClient solanaRpcClient,
        @Value("${helium.wallet.custody.sol.fee-payer:}") String feePayer
    ) {
        this(solanaRpcClient, null, null, Clock.systemUTC(), feePayer, 100_000L);
    }

    @Autowired
    public SolanaTransactionBuilder(
        SolanaRpcClient solanaRpcClient,
        BlockchainNetworkRepository networkRepository,
        SolDurableNonceRepository durableNonceRepository,
        Clock clock,
        @Value("${helium.wallet.custody.sol.fee-payer:}") String feePayer,
        @Value("${helium.wallet.solana.max-priority-fee-micro-lamports:100000}") long maxPriorityFeeMicroLamports
    ) {
        this.solanaRpcClient = solanaRpcClient;
        this.networkRepository = networkRepository;
        this.durableNonceRepository = durableNonceRepository;
        this.clock = clock;
        this.feePayer = feePayer == null ? "" : feePayer.trim();
        this.maxPriorityFeeMicroLamports = Math.max(0L, maxPriorityFeeMicroLamports);
    }

    @Override
    public String assetCode() {
        return "SOL";
    }

    @Override
    public UnsignedTransactionDraft build(Withdrawal withdrawal, FeeTier feeTier) {
        BlockchainNetwork network = networkRepository == null
            ? null
            : networkRepository.findById(withdrawal.networkCode()).orElse(null);
        boolean isToken = network != null && network.isToken();
        if (!"SOL".equals(withdrawal.networkCode()) && (network == null || !"SOL".equals(network.networkFamily()))) {
            throw new WalletValidationException("SOL builder requires a Solana network");
        }
        if (feePayer.isBlank()) {
            throw new WalletValidationException("SOL custody fee payer is not configured");
        }
        if (feePayer.equals(withdrawal.destinationAddress())) {
            throw new WalletValidationException("SOL destination address cannot equal custody fee payer");
        }

        byte[] payerBytes = Base58.decodePublicKey(feePayer, "SOL custody fee payer");
        byte[] destBytes = Base58.decodePublicKey(withdrawal.destinationAddress(), "SOL destination address");

        SolDurableNonce claimedNonce = durableNonceRepository == null
            ? null
            : durableNonceRepository.claimAvailable(withdrawal.networkCode()).orElse(null);
        String blockhashOrNonce = resolveBlockhash(withdrawal, claimedNonce);
        byte[] blockhashBytes = Base58.decodePublicKey(blockhashOrNonce, "SOL recent blockhash");

        int percentile = switch (feeTier == null ? FeeTier.MEDIUM : feeTier) {
            case SLOW -> 25;
            case FAST -> 85;
            case MEDIUM -> 50;
        };
        long estimatedPriority = solanaRpcClient
            .estimatePriorityFeeLamports(List.of(feePayer, withdrawal.destinationAddress()), percentile)
            .longValueExact();
        long priorityFeeMicroLamports = Math.min(maxPriorityFeeMicroLamports, Math.max(0L, estimatedPriority));

        byte[] message;
        String format;
        int computeLimit;
        if (isToken) {
            int decimals = network.tokenDecimals() == null ? 6 : network.tokenDecimals();
            long rawUnits = toTokenRawUnits(withdrawal.amount(), decimals);
            String mintAddress = network.tokenContractAddress();
            if (solanaRpcClient.getSplTokenBalanceRaw(feePayer, mintAddress).compareTo(BigInteger.valueOf(rawUnits)) < 0) {
                throw new WalletValidationException("SOL custody wallet has insufficient " + network.assetCode() + " SPL token balance");
            }
            message = compileSplTransferMessage(
                payerBytes, destBytes, mintAddress, rawUnits, decimals,
                blockhashBytes, claimedNonce, priorityFeeMicroLamports
            );
            format = "SPL_SOLANA_V0";
            computeLimit = SPL_COMPUTE_UNIT_LIMIT;
        } else {
            long lamports = toLamports(withdrawal.amount());
            BigDecimal destBalance = solanaRpcClient.getBalance(withdrawal.destinationAddress());
            if (destBalance.signum() == 0) {
                long rentMinimum = solanaRpcClient.getMinimumBalanceForRentExemption(0);
                if (lamports < rentMinimum) {
                    throw new WalletValidationException(
                        "SOL transfer to empty account must be at least rent-exempt minimum (" + rentMinimum + " lamports)"
                    );
                }
            }
            message = compileNativeTransferMessage(
                payerBytes, destBytes, blockhashBytes, claimedNonce, lamports, priorityFeeMicroLamports
            );
            format = "SOLANA_V0";
            computeLimit = NATIVE_COMPUTE_UNIT_LIMIT;
        }

        BigDecimal networkFee = solanaRpcClient.getFeeForMessage(message);
        BigDecimal requiredNativeSol = isToken ? networkFee : withdrawal.amount().add(networkFee);
        if (solanaRpcClient.getBalance(feePayer).compareTo(requiredNativeSol) < 0) {
            throw new WalletValidationException("SOL custody fee payer has insufficient balance for withdrawal and network fee");
        }
        byte[] unsignedTransaction = serializeUnsignedTransaction(message);
        return new UnsignedTransactionDraft(
            format,
            "solana-v0-v2",
            Base64.getEncoder().encodeToString(unsignedTransaction),
            null,
            null,
            blockhashOrNonce,
            claimedNonce != null ? claimedNonce.nonceAccount() : null,
            networkFee,
            "{\"feeTier\":\"" + feeTier + "\",\"feePayer\":\"" + feePayer
                + "\",\"computeUnitLimit\":" + computeLimit
                + ",\"priorityFeeMicroLamports\":" + priorityFeeMicroLamports
                + (claimedNonce != null ? ",\"durableNonceAccount\":\"" + claimedNonce.nonceAccount() + "\"" : "")
                + "}"
        );
    }

    private String resolveBlockhash(Withdrawal withdrawal, SolDurableNonce claimedNonce) {
        if (claimedNonce != null) {
            String liveNonceHash = solanaRpcClient.getDurableNonceValue(claimedNonce.nonceAccount());
            String selected = liveNonceHash != null ? liveNonceHash : claimedNonce.currentNonceHash();
            if (selected != null && !selected.isBlank()) {
                claimedNonce.claim(withdrawal.id(), selected, clock.instant());
                durableNonceRepository.save(claimedNonce);
                return selected;
            }
        }
        return solanaRpcClient.getRecentBlockhash();
    }

    private static byte[] compileNativeTransferMessage(
        byte[] feePayer,
        byte[] destination,
        byte[] blockhash,
        SolDurableNonce durableNonce,
        long lamports,
        long priorityFeeMicroLamports
    ) {
        AccountTable table = new AccountTable(feePayer);
        int sysIdx = table.addReadonlyUnsigned(SYSTEM_PROGRAM);
        int cbIdx = table.addReadonlyUnsigned(COMPUTE_BUDGET_PROGRAM);
        int destIdx = table.addWritableUnsigned(destination);

        List<CompiledInstruction> instructions = new ArrayList<>();
        if (durableNonce != null) {
            int nonceIdx = table.addWritableUnsigned(Base58.decodePublicKey(durableNonce.nonceAccount(), "nonceAccount"));
            int recentSysvarIdx = table.addReadonlyUnsigned(RECENT_BLOCKHASHES_SYSVAR);
            instructions.add(new CompiledInstruction(sysIdx, List.of(nonceIdx, recentSysvarIdx, 0), advanceNonceAccountData()));
        }
        instructions.add(new CompiledInstruction(cbIdx, List.of(), computeUnitLimitData(NATIVE_COMPUTE_UNIT_LIMIT)));
        instructions.add(new CompiledInstruction(cbIdx, List.of(), computeUnitPriceData(priorityFeeMicroLamports)));
        instructions.add(new CompiledInstruction(sysIdx, List.of(0, destIdx), transferData(lamports)));
        return compileV0Message(table, blockhash, instructions);
    }

    private static byte[] compileSplTransferMessage(
        byte[] feePayer,
        byte[] destOwner,
        String mintAddress,
        long rawUnits,
        int decimals,
        byte[] blockhash,
        SolDurableNonce durableNonce,
        long priorityFeeMicroLamports
    ) {
        byte[] mintBytes = Base58.decodePublicKey(mintAddress, "SPL mint address");
        byte[] sourceAta = findAssociatedTokenAddress(feePayer, mintBytes);
        byte[] destAta = findAssociatedTokenAddress(destOwner, mintBytes);

        AccountTable table = new AccountTable(feePayer);
        int srcAtaIdx = table.addWritableUnsigned(sourceAta);
        int destAtaIdx = table.addWritableUnsigned(destAta);
        int destOwnerIdx = table.addReadonlyUnsigned(destOwner);
        int mintIdx = table.addReadonlyUnsigned(mintBytes);
        int sysIdx = table.addReadonlyUnsigned(SYSTEM_PROGRAM);
        int tokenIdx = table.addReadonlyUnsigned(SPL_TOKEN_PROGRAM);
        int ataProgIdx = table.addReadonlyUnsigned(ASSOCIATED_TOKEN_PROGRAM);
        int cbIdx = table.addReadonlyUnsigned(COMPUTE_BUDGET_PROGRAM);

        List<CompiledInstruction> instructions = new ArrayList<>();
        if (durableNonce != null) {
            int nonceIdx = table.addWritableUnsigned(Base58.decodePublicKey(durableNonce.nonceAccount(), "nonceAccount"));
            int recentSysvarIdx = table.addReadonlyUnsigned(RECENT_BLOCKHASHES_SYSVAR);
            instructions.add(new CompiledInstruction(sysIdx, List.of(nonceIdx, recentSysvarIdx, 0), advanceNonceAccountData()));
        }
        instructions.add(new CompiledInstruction(cbIdx, List.of(), computeUnitLimitData(SPL_COMPUTE_UNIT_LIMIT)));
        instructions.add(new CompiledInstruction(cbIdx, List.of(), computeUnitPriceData(priorityFeeMicroLamports)));
        // CreateAssociatedTokenAccountIdempotent (instruction byte 1)
        instructions.add(new CompiledInstruction(
            ataProgIdx,
            List.of(0, destAtaIdx, destOwnerIdx, mintIdx, sysIdx, tokenIdx),
            new byte[] { 1 }
        ));
        // SPL Token TransferChecked (instruction 12: u8=12, u64 amount LE, u8 decimals)
        instructions.add(new CompiledInstruction(
            tokenIdx,
            List.of(srcAtaIdx, mintIdx, destAtaIdx, 0),
            transferCheckedData(rawUnits, decimals)
        ));
        return compileV0Message(table, blockhash, instructions);
    }

    private static byte[] compileV0Message(AccountTable table, byte[] blockhash, List<CompiledInstruction> instructions) {
        List<AccountEntry> ordered = table.buildOrdered();
        Map<ByteKey, Integer> indexMap = new LinkedHashMap<>();
        int readonlySigned = 0;
        int writableUnsigned = 0;
        int readonlyUnsigned = 0;
        for (int i = 0; i < ordered.size(); i++) {
            AccountEntry e = ordered.get(i);
            indexMap.put(e.key(), i);
            if (!e.signer()) {
                if (e.writable()) {
                    writableUnsigned++;
                } else {
                    readonlyUnsigned++;
                }
            } else if (!e.writable()) {
                readonlySigned++;
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x80); // v0 versioned message
        out.write(1); // numRequiredSignatures (feePayer at index 0)
        out.write(readonlySigned);
        out.write(readonlyUnsigned);
        writeShortVec(out, ordered.size());
        for (AccountEntry entry : ordered) {
            out.writeBytes(entry.key().bytes());
        }
        out.writeBytes(blockhash);
        writeShortVec(out, instructions.size());
        for (CompiledInstruction instr : instructions) {
            out.write(table.remappedIndex(instr.tableSlot(), indexMap));
            writeShortVec(out, instr.accountSlots().size());
            for (int slot : instr.accountSlots()) {
                out.write(table.remappedIndex(slot, indexMap));
            }
            writeShortVec(out, instr.data().length);
            out.writeBytes(instr.data());
        }
        writeShortVec(out, 0); // addressLookupTables
        return out.toByteArray();
    }

    static byte[] findAssociatedTokenAddress(byte[] walletOwner, byte[] mint) {
        byte[] tokenProgram = Base58.decodePublicKey(SPL_TOKEN_PROGRAM, "tokenProgram");
        byte[] ataProgram = Base58.decodePublicKey(ASSOCIATED_TOKEN_PROGRAM, "ataProgram");
        byte[] marker = "ProgramDerivedAddress".getBytes(StandardCharsets.UTF_8);
        for (int bump = 255; bump >= 0; bump--) {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                digest.update(walletOwner);
                digest.update(tokenProgram);
                digest.update(mint);
                digest.update((byte) bump);
                digest.update(ataProgram);
                digest.update(marker);
                byte[] candidate = digest.digest();
                if (!isOnEd25519Curve(candidate)) {
                    return candidate;
                }
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException("SHA-256 unavailable", ex);
            }
        }
        throw new WalletValidationException("Unable to derive Associated Token Address off Ed25519 curve");
    }

    private static boolean isOnEd25519Curve(byte[] candidate) {
        if (candidate.length != 32) {
            return false;
        }
        byte[] le = Arrays.copyOf(candidate, 32);
        int signBit = (le[31] & 0x80) >>> 7;
        le[31] &= 0x7f;
        byte[] be = new byte[32];
        for (int i = 0; i < 32; i++) {
            be[i] = le[31 - i];
        }
        BigInteger y = new BigInteger(1, be);
        if (y.compareTo(ED25519_P) >= 0) {
            return false;
        }
        BigInteger y2 = y.multiply(y).mod(ED25519_P);
        BigInteger u = y2.subtract(BigInteger.ONE).mod(ED25519_P);
        BigInteger v = ED25519_D.multiply(y2).add(BigInteger.ONE).mod(ED25519_P);
        if (v.signum() == 0) {
            return false;
        }
        BigInteger x2 = u.multiply(v.modInverse(ED25519_P)).mod(ED25519_P);
        if (x2.signum() == 0) {
            return signBit == 0;
        }
        BigInteger exp = ED25519_P.subtract(BigInteger.ONE).shiftRight(1);
        return x2.modPow(exp, ED25519_P).equals(BigInteger.ONE);
    }

    private static long toLamports(BigDecimal amount) {
        try {
            return amount.multiply(LAMPORTS_PER_SOL).longValueExact();
        } catch (ArithmeticException exception) {
            throw new WalletValidationException("SOL withdrawal amount cannot be represented in lamports");
        }
    }

    private static long toTokenRawUnits(BigDecimal amount, int decimals) {
        try {
            return amount.movePointRight(decimals).longValueExact();
        } catch (ArithmeticException ex) {
            throw new WalletValidationException("SPL token withdrawal amount precision exceeds " + decimals + " decimals");
        }
    }

    private static byte[] serializeUnsignedTransaction(byte[] message) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeShortVec(out, 1);
        out.writeBytes(new byte[64]);
        out.writeBytes(message);
        return out.toByteArray();
    }

    private static byte[] computeUnitLimitData(int computeUnits) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(2);
        writeLittleEndian(out, computeUnits, 4);
        return out.toByteArray();
    }

    private static byte[] computeUnitPriceData(long priorityFeeMicroLamports) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(3);
        writeLittleEndian(out, priorityFeeMicroLamports, 8);
        return out.toByteArray();
    }

    private static byte[] transferData(long lamports) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeLittleEndian(out, 2, 4);
        writeLittleEndian(out, lamports, 8);
        return out.toByteArray();
    }

    private static byte[] advanceNonceAccountData() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeLittleEndian(out, 4, 4);
        return out.toByteArray();
    }

    private static byte[] transferCheckedData(long amount, int decimals) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(12);
        writeLittleEndian(out, amount, 8);
        out.write(decimals & 0xff);
        return out.toByteArray();
    }

    private static void writeShortVec(ByteArrayOutputStream out, int value) {
        int remaining = value;
        do {
            int next = remaining & 0x7f;
            remaining >>>= 7;
            out.write(remaining == 0 ? next : next | 0x80);
        } while (remaining != 0);
    }

    private static void writeLittleEndian(ByteArrayOutputStream out, long value, int bytes) {
        for (int i = 0; i < bytes; i++) {
            out.write((int) (value >>> (8 * i)) & 0xff);
        }
    }

    private record CompiledInstruction(int tableSlot, List<Integer> accountSlots, byte[] data) {}

    private record AccountEntry(ByteKey key, boolean signer, boolean writable, int initialSlot) {}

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

    private static final class AccountTable {
        private final List<AccountEntry> entries = new ArrayList<>();

        private AccountTable(byte[] feePayer) {
            entries.add(new AccountEntry(new ByteKey(feePayer), true, true, 0));
        }

        private int addWritableUnsigned(byte[] pubkey) {
            return add(pubkey, true);
        }

        private int addReadonlyUnsigned(String base58) {
            return add(Base58.decodePublicKey(base58, "program"), false);
        }

        private int addReadonlyUnsigned(byte[] pubkey) {
            return add(pubkey, false);
        }

        private int add(byte[] pubkey, boolean writable) {
            ByteKey key = new ByteKey(pubkey);
            for (int i = 0; i < entries.size(); i++) {
                AccountEntry cur = entries.get(i);
                if (cur.key().equals(key)) {
                    if (writable && !cur.writable()) {
                        entries.set(i, new AccountEntry(key, cur.signer(), true, cur.initialSlot()));
                    }
                    return i;
                }
            }
            int slot = entries.size();
            entries.add(new AccountEntry(key, false, writable, slot));
            return slot;
        }

        private List<AccountEntry> buildOrdered() {
            List<AccountEntry> sorted = new ArrayList<>(entries);
            sorted.sort(Comparator.comparingInt(AccountTable::privilegeBucket).thenComparingInt(AccountEntry::initialSlot));
            return sorted;
        }

        private int remappedIndex(int initialSlot, Map<ByteKey, Integer> orderedIndexMap) {
            return orderedIndexMap.get(entries.get(initialSlot).key());
        }

        private static int privilegeBucket(AccountEntry e) {
            if (e.signer() && e.writable()) return 0;
            if (e.signer() && !e.writable()) return 1;
            if (!e.signer() && e.writable()) return 2;
            return 3;
        }
    }

    private static final class Base58 {
        private static final String ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";

        private static byte[] decodePublicKey(String value, String field) {
            if (value == null || value.isBlank()) {
                throw new WalletValidationException(field + " is required");
            }
            BigInteger number = BigInteger.ZERO;
            for (char character : value.toCharArray()) {
                int index = ALPHABET.indexOf(character);
                if (index < 0) {
                    throw new WalletValidationException(field + " is not a Base58 value");
                }
                number = number.multiply(BigInteger.valueOf(58)).add(BigInteger.valueOf(index));
            }
            byte[] encoded = number.toByteArray();
            int leadingZeroes = 0;
            while (leadingZeroes < value.length() && value.charAt(leadingZeroes) == '1') {
                leadingZeroes++;
            }
            int start = encoded[0] == 0 ? 1 : 0;
            byte[] decoded = new byte[leadingZeroes + encoded.length - start];
            System.arraycopy(encoded, start, decoded, leadingZeroes, encoded.length - start);
            if (decoded.length != 32) {
                throw new WalletValidationException(field + " must decode to a 32-byte public key");
            }
            return decoded;
        }
    }
}
