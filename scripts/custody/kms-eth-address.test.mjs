import assert from "node:assert/strict";
import { createPrivateKey, createPublicKey } from "node:crypto";
import { test } from "node:test";
import { ethAddressFromSpkiDer, toChecksumAddress } from "./kms-eth-address.mjs";

// secp256k1 private key = 1, so the public key is the generator point G.
const G_X = "79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798";
const G_Y = "483ada7726a3c4655da4fbfc0e1108a8fd17b448a68554199c47d08ffb10d4b8";

function spkiForPrivateKeyOne() {
  const jwk = {
    kty: "EC",
    crv: "secp256k1",
    d: Buffer.from("0".repeat(63) + "1", "hex").toString("base64url"),
    x: Buffer.from(G_X, "hex").toString("base64url"),
    y: Buffer.from(G_Y, "hex").toString("base64url")
  };
  const privateKey = createPrivateKey({ key: jwk, format: "jwk" });
  return createPublicKey(privateKey).export({ format: "der", type: "spki" });
}

test("derives the well-known address of private key 1", () => {
  const { address, compressedPublicKeyHex } = ethAddressFromSpkiDer(spkiForPrivateKeyOne());
  assert.equal(address, "0x7E5F4552091A69125d5DfCb7b8C2659029395Bdf");
  assert.equal(compressedPublicKeyHex, "02" + G_X);
});

test("applies EIP-55 checksums", () => {
  // Test vectors from EIP-55.
  assert.equal(toChecksumAddress("0x5aaeb6053f3e94c9b9a09f33669435e7ef1beaed"), "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed");
  assert.equal(toChecksumAddress("0xfb6916095ca1df60bb79ce92ce3ea74c37c5d359"), "0xfB6916095ca1df60bB79Ce92cE3Ea74c37c5d359");
});

test("rejects keys that are not secp256k1", () => {
  const p256 = createPublicKey({
    key: { kty: "EC", crv: "P-256", x: "f83OJ3D2xF1Bg8vub9tLe1gHMzV76e8Tus9uPHvRVEU", y: "x_FEzRu9m36HLN_tue659LNpXW6pCyStikYjKIWI5a0" },
    format: "jwk"
  }).export({ format: "der", type: "spki" });
  assert.throws(() => ethAddressFromSpkiDer(p256), /secp256k1/);
});
