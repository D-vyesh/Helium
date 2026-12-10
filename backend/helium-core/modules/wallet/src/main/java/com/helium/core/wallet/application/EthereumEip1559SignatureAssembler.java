package com.helium.core.wallet.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.helium.core.wallet.domain.CustodyKey;
import com.helium.core.wallet.domain.SigningAlgorithm;
import com.helium.core.wallet.domain.UnsignedTransaction;
import com.helium.core.wallet.domain.WalletValidationException;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import org.bouncycastle.asn1.ASN1InputStream;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.ASN1Primitive;
import org.bouncycastle.asn1.ASN1Sequence;
import org.bouncycastle.math.ec.ECPoint;
import org.springframework.stereotype.Component;
import org.web3j.crypto.ECDSASignature;
import org.web3j.crypto.Hash;
import org.web3j.crypto.Keys;
import org.web3j.crypto.RawTransaction;
import org.web3j.crypto.Sign;
import org.web3j.crypto.TransactionEncoder;
import org.web3j.utils.Numeric;

@Component
public class EthereumEip1559SignatureAssembler implements TransactionSignatureAssembler {
    private static final BigInteger SECP256K1_N = org.bitcoinj.core.ECKey.CURVE.getN();
    private static final BigInteger HALF_CURVE_ORDER = org.bitcoinj.core.ECKey.HALF_CURVE_ORDER;

    private final ObjectMapper objectMapper;

    public EthereumEip1559SignatureAssembler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String assetCode() {
        return "ETH";
    }

    @Override
    public SigningRequest prepare(UnsignedTransaction unsignedTransaction, CustodyKey custodyKey) {
        if (custodyKey.algorithm() != SigningAlgorithm.SECP256K1_ECDSA) {
            throw new WalletValidationException("ETH custody key must use SECP256K1_ECDSA signing");
        }
        Eip1559Fields fields = fields(unsignedTransaction);
        byte[] signingPayload = signingPayload(fields);
        byte[] digest = Hash.sha3(signingPayload);
        return new SigningRequest(
            unsignedTransaction.assetCode(),
            unsignedTransaction.withdrawalId(),
            unsignedTransaction.serializedPayload(),
            CryptoEncoding.hex(digest),
            Base64.getEncoder().encodeToString(digest),
            custodyKey.keyAlias(),
            custodyKey.keyVersion(),
            custodyKey.algorithm(),
            "{\"format\":\"" + unsignedTransaction.format() + "\",\"chainId\":\"" + fields.chainId() + "\"}"
        );
    }

    @Override
    public SignedTransactionDraft assemble(UnsignedTransaction unsignedTransaction, SigningResult signingResult, CustodyKey custodyKey) {
        Eip1559Fields fields = fields(unsignedTransaction);
        byte[] signingPayload = signingPayload(fields);
        byte[] digest = Hash.sha3(signingPayload);
        EcdsaSignature signature = EcdsaSignature.parseAndRecover(
            signingResult.signature(),
            digest,
            custodyKey.publicKeyHex(),
            fields.fromAddress()
        );
        byte[] dataBytes = decodeOptionalHexData(fields.data());
        byte[] signedPayload = prefixTypedTransaction(rlpList(
            uint(fields.chainId()),
            uint(fields.nonce()),
            uint(fields.maxPriorityFeePerGas()),
            uint(fields.maxFeePerGas()),
            uint(fields.gasLimit()),
            bytes(CryptoEncoding.decodeHex(fields.to(), "to")),
            uint(fields.value()),
            bytes(dataBytes),
            rlpList(),
            uint(BigInteger.valueOf(signature.yParity())),
            uint(signature.r()),
            uint(signature.s())
        ));
        return new SignedTransactionDraft(
            "SIGNED_EIP1559",
            CryptoEncoding.prefixedHex(signedPayload),
            CryptoEncoding.hex(digest),
            signingResult.signature(),
            custodyKey.algorithm()
        );
    }

    public static Sign.SignatureData assembleSignatureData(String rawSignature, byte[] digest32, String expectedPublicKeyOrAddress) {
        EcdsaSignature sig = EcdsaSignature.parseAndRecover(rawSignature, digest32, expectedPublicKeyOrAddress, null);
        return new Sign.SignatureData(
            (byte) sig.yParity(),
            Numeric.toBytesPadded(sig.r(), 32),
            Numeric.toBytesPadded(sig.s(), 32)
        );
    }

    public static byte[] rlpEncodeSignedEip1559(RawTransaction tx, Sign.SignatureData signatureData) {
        return TransactionEncoder.encode(tx, signatureData);
    }

    private Eip1559Fields fields(UnsignedTransaction unsignedTransaction) {
        try {
            JsonNode json = objectMapper.readTree(unsignedTransaction.serializedPayload());
            return new Eip1559Fields(
                new BigInteger(json.path("chainId").asText()),
                new BigInteger(json.path("nonce").asText()),
                new BigInteger(json.path("gasLimit").asText()),
                new BigInteger(json.path("maxFeePerGas").asText()),
                new BigInteger(json.path("maxPriorityFeePerGas").asText()),
                json.path("from").isTextual() ? json.path("from").asText() : null,
                json.path("to").asText(),
                new BigInteger(json.path("value").asText()),
                json.path("data").asText("0x")
            );
        } catch (Exception exception) {
            throw new WalletValidationException("ETH unsigned transaction payload is invalid");
        }
    }

    private static byte[] signingPayload(Eip1559Fields fields) {
        return prefixTypedTransaction(rlpList(
            uint(fields.chainId()),
            uint(fields.nonce()),
            uint(fields.maxPriorityFeePerGas()),
            uint(fields.maxFeePerGas()),
            uint(fields.gasLimit()),
            bytes(CryptoEncoding.decodeHex(fields.to(), "to")),
            uint(fields.value()),
            bytes(decodeOptionalHexData(fields.data())),
            rlpList()
        ));
    }

    private static byte[] decodeOptionalHexData(String data) {
        if (data == null || data.isBlank() || "0x".equalsIgnoreCase(data.trim()) || "0X".equals(data.trim())) {
            return new byte[0];
        }
        return CryptoEncoding.decodeHex(data, "data");
    }

    private static byte[] prefixTypedTransaction(byte[] rlp) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x02);
        out.writeBytes(rlp);
        return out.toByteArray();
    }

    private static byte[] uint(BigInteger value) {
        if (value.signum() < 0) {
            throw new WalletValidationException("Ethereum numeric field cannot be negative");
        }
        if (BigInteger.ZERO.equals(value)) {
            return bytes(new byte[0]);
        }
        byte[] encoded = value.toByteArray();
        int start = encoded[0] == 0 ? 1 : 0;
        byte[] clean = new byte[encoded.length - start];
        System.arraycopy(encoded, start, clean, 0, clean.length);
        return bytes(clean);
    }

    private static byte[] bytes(byte[] value) {
        return encode(value, 0x80);
    }

    private static byte[] rlpList(byte[]... values) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        for (byte[] value : values) {
            payload.writeBytes(value);
        }
        return encode(payload.toByteArray(), 0xc0);
    }

    private static byte[] encode(byte[] payload, int offset) {
        if (offset == 0x80 && payload.length == 1 && (payload[0] & 0xff) < 0x80) {
            return payload;
        }
        if (payload.length <= 55) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(offset + payload.length);
            out.writeBytes(payload);
            return out.toByteArray();
        }
        byte[] length = unsigned(BigInteger.valueOf(payload.length));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(offset + 55 + length.length);
        out.writeBytes(length);
        out.writeBytes(payload);
        return out.toByteArray();
    }

    private static byte[] unsigned(BigInteger value) {
        byte[] encoded = value.toByteArray();
        int start = encoded[0] == 0 ? 1 : 0;
        byte[] clean = new byte[encoded.length - start];
        System.arraycopy(encoded, start, clean, 0, clean.length);
        return clean;
    }

    private record Eip1559Fields(
        BigInteger chainId,
        BigInteger nonce,
        BigInteger gasLimit,
        BigInteger maxFeePerGas,
        BigInteger maxPriorityFeePerGas,
        String fromAddress,
        String to,
        BigInteger value,
        String data
    ) {}

    private record EcdsaSignature(int yParity, BigInteger r, BigInteger s) {
        private static EcdsaSignature parseAndRecover(
            String rawSignature,
            byte[] digest,
            String custodyPublicKeyHex,
            String fallbackFromAddress
        ) {
            byte[] bytes = CryptoEncoding.decodeSignature(rawSignature);
            BigInteger r;
            BigInteger s;
            Integer hintedParity = null;

            if (bytes.length == 65) {
                byte recovery = bytes[64];
                if (recovery == 27 || recovery == 28) {
                    hintedParity = recovery - 27;
                } else if (recovery == 0 || recovery == 1) {
                    hintedParity = (int) recovery;
                } else {
                    throw new WalletValidationException("ETH custody signature recovery id must be 0/1 or 27/28");
                }
                r = new BigInteger(1, Arrays.copyOfRange(bytes, 0, 32));
                s = new BigInteger(1, Arrays.copyOfRange(bytes, 32, 64));
            } else if (bytes.length == 64) {
                r = new BigInteger(1, Arrays.copyOfRange(bytes, 0, 32));
                s = new BigInteger(1, Arrays.copyOfRange(bytes, 32, 64));
            } else if (bytes.length >= 8 && bytes[0] == 0x30) {
                BigInteger[] rs = parseDerSignature(bytes);
                r = rs[0];
                s = rs[1];
            } else {
                throw new WalletValidationException("ETH custody signature must be 64-byte, 65-byte, or ASN.1 DER (" + bytes.length + " bytes)");
            }

            if (r.signum() <= 0 || r.compareTo(SECP256K1_N) >= 0) {
                throw new WalletValidationException("ETH signature r scalar is out of curve range");
            }
            if (s.signum() <= 0 || s.compareTo(SECP256K1_N) >= 0) {
                throw new WalletValidationException("ETH signature s scalar is out of curve range");
            }
            // Enforce EIP-2 low-s canonical form
            boolean flipped = false;
            if (s.compareTo(HALF_CURVE_ORDER) > 0) {
                s = SECP256K1_N.subtract(s);
                flipped = true;
            }
            if (hintedParity != null && flipped) {
                hintedParity = hintedParity ^ 1;
            }

            String expectedAddress = resolveExpectedAddress(custodyPublicKeyHex, fallbackFromAddress);
            int parity = resolveYParity(r, s, digest, hintedParity, expectedAddress);
            return new EcdsaSignature(parity, r, s);
        }

        private static BigInteger[] parseDerSignature(byte[] derBytes) {
            try (ASN1InputStream asn1 = new ASN1InputStream(derBytes)) {
                ASN1Primitive primitive = asn1.readObject();
                if (!(primitive instanceof ASN1Sequence seq) || seq.size() < 2) {
                    throw new WalletValidationException("Invalid ASN.1 DER ECDSA signature sequence");
                }
                ASN1Integer rInt = (ASN1Integer) seq.getObjectAt(0);
                ASN1Integer sInt = (ASN1Integer) seq.getObjectAt(1);
                return new BigInteger[] { rInt.getPositiveValue(), sInt.getPositiveValue() };
            } catch (WalletValidationException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new WalletValidationException("Invalid ASN.1 DER ECDSA signature: " + ex.getMessage());
            }
        }

        private static int resolveYParity(
            BigInteger r,
            BigInteger s,
            byte[] digest,
            Integer hintedParity,
            String expectedAddress
        ) {
            if (expectedAddress != null) {
                ECDSASignature canonical = new ECDSASignature(r, s);
                for (int recId = 0; recId < 2; recId++) {
                    BigInteger recoveredPubKey = Sign.recoverFromSignature(recId, canonical, digest);
                    if (recoveredPubKey != null) {
                        String recoveredAddr = Keys.getAddress(recoveredPubKey).toLowerCase(Locale.ROOT);
                        if (expectedAddress.equals(recoveredAddr)) {
                            return recId;
                        }
                    }
                }
                throw new WalletValidationException(
                    "ETH custody signature did not recover to expected address 0x" + expectedAddress
                );
            }
            if (hintedParity != null) {
                return hintedParity;
            }
            throw new WalletValidationException(
                "ETH custody key publicKeyHex is required to recover yParity from DER/64-byte signature"
            );
        }

        private static String resolveExpectedAddress(String publicKeyHex, String fallbackFromAddress) {
            String candidate = publicKeyHex != null && !publicKeyHex.isBlank() ? publicKeyHex : fallbackFromAddress;
            if (candidate == null || candidate.isBlank()) {
                return null;
            }
            String clean = CryptoEncoding.cleanHex(candidate, "publicKeyHex").toLowerCase(Locale.ROOT);
            if (clean.length() == 40) {
                return clean;
            }
            byte[] raw = CryptoEncoding.decodeHex(clean, "publicKeyHex");
            if (raw.length == 33) {
                ECPoint point = org.bitcoinj.core.ECKey.CURVE.getCurve().decodePoint(raw);
                byte[] uncompressed = point.getEncoded(false);
                byte[] noPrefix = Arrays.copyOfRange(uncompressed, 1, uncompressed.length);
                return Numeric.toHexStringNoPrefix(Arrays.copyOfRange(Hash.sha3(noPrefix), 12, 32)).toLowerCase(Locale.ROOT);
            }
            if (raw.length == 65 && raw[0] == 0x04) {
                byte[] noPrefix = Arrays.copyOfRange(raw, 1, raw.length);
                return Numeric.toHexStringNoPrefix(Arrays.copyOfRange(Hash.sha3(noPrefix), 12, 32)).toLowerCase(Locale.ROOT);
            }
            if (raw.length == 64) {
                return Numeric.toHexStringNoPrefix(Arrays.copyOfRange(Hash.sha3(raw), 12, 32)).toLowerCase(Locale.ROOT);
            }
            throw new WalletValidationException("ETH custody publicKeyHex must be 20, 33, 64, or 65 bytes");
        }
    }
}
