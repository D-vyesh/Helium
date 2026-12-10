package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.UnsignedTransaction;
import com.helium.core.wallet.domain.WalletValidationException;
import java.util.Arrays;
import java.util.Base64;
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import org.springframework.stereotype.Component;

@Component
public class SolanaVersionedTransactionSignatureAssembler implements TransactionSignatureAssembler {
    @Override
    public String assetCode() {
        return "SOL";
    }

    @Override
    public SigningRequest prepare(UnsignedTransaction unsignedTransaction, CustodyKey custodyKey) {
        if (custodyKey.algorithm() != SigningAlgorithm.ED25519) {
            throw new WalletValidationException("SOL custody key must use ED25519 signing");
        }
        byte[] unsignedTransactionBytes = Base64.getDecoder().decode(unsignedTransaction.serializedPayload());
        byte[] message = extractMessage(unsignedTransactionBytes);
        verifyFeePayerMatchesCustodyKey(message, custodyKey.publicKeyHex());
        return new SigningRequest(
            unsignedTransaction.assetCode(),
            unsignedTransaction.withdrawalId(),
            unsignedTransaction.serializedPayload(),
            CryptoEncoding.sha256Hex(message),
            Base64.getEncoder().encodeToString(message),
            custodyKey.keyAlias(),
            custodyKey.keyVersion(),
            custodyKey.algorithm(),
            "{\"format\":\"" + unsignedTransaction.format() + "\"}"
        );
    }

    @Override
    public SignedTransactionDraft assemble(UnsignedTransaction unsignedTransaction, SigningResult signingResult, CustodyKey custodyKey) {
        byte[] signature = CryptoEncoding.decodeSignature(signingResult.signature());
        if (signature.length != 64) {
            throw new WalletValidationException("SOL custody signature must be 64 bytes");
        }
        byte[] unsignedTransactionBytes = Base64.getDecoder().decode(unsignedTransaction.serializedPayload());
        byte[] message = extractMessage(unsignedTransactionBytes);
        verifyEd25519Signature(message, signature, custodyKey.publicKeyHex());

        SignatureLayout layout = signatureLayout(unsignedTransactionBytes);
        byte[] signed = unsignedTransactionBytes.clone();
        System.arraycopy(signature, 0, signed, layout.signatureStart(), 64);
        return new SignedTransactionDraft(
            "SIGNED_SOLANA_V0",
            Base64.getEncoder().encodeToString(signed),
            CryptoEncoding.sha256Hex(message),
            signingResult.signature(),
            custodyKey.algorithm()
        );
    }

    private static void verifyFeePayerMatchesCustodyKey(byte[] message, String publicKeyHex) {
        if (publicKeyHex == null || publicKeyHex.isBlank()) {
            return;
        }
        byte[] expectedPubKey = normalizeEd25519PubKey(publicKeyHex);
        int offset = (message[0] & 0x80) != 0 ? 4 : 3; // versioned prefix (0x80 + 3-byte header) vs legacy (3-byte header)
        ShortVec numKeys = readShortVec(message, offset);
        int firstKeyStart = numKeys.nextOffset();
        if (numKeys.value() < 1 || message.length < firstKeyStart + 32) {
            throw new WalletValidationException("SOL message does not contain accountKeys[0]");
        }
        byte[] feePayerKey = Arrays.copyOfRange(message, firstKeyStart, firstKeyStart + 32);
        if (!Arrays.equals(expectedPubKey, feePayerKey)) {
            throw new WalletValidationException("SOL transaction fee payer does not match active custody public key");
        }
    }

    static void verifyEd25519Signature(byte[] message, byte[] signature64, String publicKeyHex) {
        if (publicKeyHex == null || publicKeyHex.isBlank()) {
            throw new WalletValidationException("SOL custody key is missing publicKeyHex for signature verification");
        }
        byte[] pubKeyBytes = normalizeEd25519PubKey(publicKeyHex);
        Ed25519Signer verifier = new Ed25519Signer();
        verifier.init(false, new Ed25519PublicKeyParameters(pubKeyBytes, 0));
        verifier.update(message, 0, message.length);
        if (!verifier.verifySignature(signature64)) {
            throw new WalletValidationException("SOL Ed25519 signature failed cryptographic verification");
        }
    }

    private static byte[] normalizeEd25519PubKey(String publicKeyHex) {
        byte[] raw = CryptoEncoding.decodeHex(publicKeyHex, "publicKeyHex");
        if (raw.length == 32) {
            return raw;
        }
        if (raw.length == 33 && raw[0] == 0x00) {
            return Arrays.copyOfRange(raw, 1, 33);
        }
        throw new WalletValidationException("SOL custody publicKeyHex must decode to 32 bytes (got " + raw.length + ")");
    }

    private static byte[] extractMessage(byte[] transaction) {
        SignatureLayout layout = signatureLayout(transaction);
        byte[] message = new byte[transaction.length - layout.messageStart()];
        System.arraycopy(transaction, layout.messageStart(), message, 0, message.length);
        return message;
    }

    private static SignatureLayout signatureLayout(byte[] transaction) {
        ShortVec count = readShortVec(transaction, 0);
        if (count.value() != 1) {
            throw new WalletValidationException("SOL unsigned transaction must contain one custody signature slot");
        }
        int signatureStart = count.nextOffset();
        int messageStart = signatureStart + 64;
        if (transaction.length <= messageStart) {
            throw new WalletValidationException("SOL unsigned transaction does not contain a message");
        }
        return new SignatureLayout(signatureStart, messageStart);
    }

    private static ShortVec readShortVec(byte[] bytes, int offset) {
        int value = 0;
        int shift = 0;
        int index = offset;
        while (index < bytes.length) {
            int current = bytes[index++] & 0xff;
            value |= (current & 0x7f) << shift;
            if ((current & 0x80) == 0) {
                return new ShortVec(value, index);
            }
            shift += 7;
            if (shift > 28) {
                break;
            }
        }
        throw new WalletValidationException("SOL transaction shortvec is invalid");
    }

    private record ShortVec(int value, int nextOffset) {}

    private record SignatureLayout(int signatureStart, int messageStart) {}
}
