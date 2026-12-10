package com.helium.core.wallet.application;

import com.helium.core.wallet.domain.WalletValidationException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

final class CryptoEncoding {
    private static final HexFormat HEX = HexFormat.of();
    private static final Pattern HEX_PATTERN = Pattern.compile("^[0-9a-fA-F]+$");

    private CryptoEncoding() {}

    static String sha256Hex(byte[] payload) {
        try {
            return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    static byte[] decodeHex(String value, String field) {
        String text = cleanHex(value, field);
        try {
            return HEX.parseHex(text);
        } catch (IllegalArgumentException exception) {
            throw new WalletValidationException(field + " is not valid hex");
        }
    }

    static String hex(byte[] value) {
        return HEX.formatHex(value);
    }

    static String prefixedHex(byte[] value) {
        return "0x" + hex(value);
    }

    static String cleanHex(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new WalletValidationException(field + " is required");
        }
        String text = value.trim();
        if (text.startsWith("0x") || text.startsWith("0X")) {
            text = text.substring(2);
        }
        if (text.isEmpty() || (text.length() & 1) == 1) {
            throw new WalletValidationException(field + " hex length must be non-empty and even");
        }
        return text;
    }

    static byte[] decodeSignature(String signature) {
        if (signature == null || signature.isBlank()) {
            throw new WalletValidationException("signature is required");
        }
        String text = signature.trim();
        if (text.startsWith("vault:")) {
            text = text.substring(text.lastIndexOf(':') + 1).trim();
            if (text.isEmpty()) {
                throw new WalletValidationException("Vault signature payload is empty");
            }
        }
        if (text.startsWith("0x") || text.startsWith("0X")) {
            return decodeHex(text, "signature");
        }
        // Unprefixed exact-length hex signatures (64-byte Ed25519/r+s = 128 chars, 65-byte r+s+v = 130 chars, or ASN.1 DER 0x30...)
        if (HEX_PATTERN.matcher(text).matches()
            && (text.length() == 128 || text.length() == 130 || (text.length() % 2 == 0 && text.startsWith("30")))) {
            return decodeHex(text, "signature");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(text);
            if (decoded.length == 0) {
                throw new WalletValidationException("signature is empty");
            }
            return decoded;
        } catch (IllegalArgumentException ignored) {
            return decodeHex(text, "signature");
        }
    }
}
