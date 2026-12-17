#!/usr/bin/env node
// Prints the Ethereum address of an AWS KMS secp256k1 signing key (ECC_SECG_P256K1).
//
// Usage:
//   node scripts/custody/kms-eth-address.mjs --key alias/helium-eth-hot --region ap-southeast-2
//   node scripts/custody/kms-eth-address.mjs --public-key-base64 <PublicKey from aws kms get-public-key>
//
// Output:
//   - the EIP-55 checksummed address  -> HELIUM_ETH_CUSTODY_ADDRESS
//   - the compressed public key hex   -> "Public Key Hex" in Admin -> Custody & Ops -> Bootstrap custody key
//
// Only public data is read: the private key never leaves KMS.

import { execFileSync } from "node:child_process";
import { createPublicKey } from "node:crypto";
import { fileURLToPath } from "node:url";
import { keccak_256 } from "@noble/hashes/sha3.js";

function toHex(bytes) {
  return Buffer.from(bytes).toString("hex");
}

export function toChecksumAddress(lowerHexAddress) {
  const hex = lowerHexAddress.toLowerCase().replace(/^0x/, "");
  if (!/^[0-9a-f]{40}$/.test(hex)) {
    throw new Error(`not a 20-byte hex address: ${lowerHexAddress}`);
  }
  const hash = toHex(keccak_256(Buffer.from(hex, "ascii")));
  let out = "0x";
  for (let i = 0; i < hex.length; i++) {
    out += parseInt(hash[i], 16) >= 8 ? hex[i].toUpperCase() : hex[i];
  }
  return out;
}

/** Derives the Ethereum address and compressed public key from a DER SubjectPublicKeyInfo (secp256k1). */
export function ethAddressFromSpkiDer(der) {
  const key = createPublicKey({ key: Buffer.from(der), format: "der", type: "spki" });
  const jwk = key.export({ format: "jwk" });
  if (jwk.kty !== "EC" || jwk.crv !== "secp256k1") {
    throw new Error(`expected a secp256k1 EC key (KMS key spec ECC_SECG_P256K1), got kty=${jwk.kty} crv=${jwk.crv}`);
  }
  const x = Buffer.from(jwk.x, "base64url");
  const y = Buffer.from(jwk.y, "base64url");
  if (x.length !== 32 || y.length !== 32) {
    throw new Error("unexpected secp256k1 coordinate length");
  }
  const addressBytes = keccak_256(Buffer.concat([x, y])).slice(12);
  const compressed = Buffer.concat([Buffer.from([y[31] & 1 ? 0x03 : 0x02]), x]);
  return {
    address: toChecksumAddress(toHex(addressBytes)),
    compressedPublicKeyHex: compressed.toString("hex")
  };
}

function parseArgs(argv) {
  const args = { region: "ap-southeast-2" };
  for (let i = 0; i < argv.length; i++) {
    const flag = argv[i];
    const value = argv[i + 1];
    if (flag === "--key") args.key = value;
    else if (flag === "--region") args.region = value;
    else if (flag === "--public-key-base64") args.publicKeyBase64 = value;
    else if (flag === "--help" || flag === "-h") args.help = true;
    else continue;
    if (flag !== "--help" && flag !== "-h") i++;
  }
  return args;
}

function fetchKmsPublicKey(keyId, region) {
  let raw;
  try {
    raw = execFileSync("aws", ["kms", "get-public-key", "--key-id", keyId, "--region", region, "--output", "json"], {
      encoding: "utf8",
      stdio: ["ignore", "pipe", "pipe"]
    });
  } catch (error) {
    const stderr = error.stderr ? String(error.stderr).trim() : error.message;
    throw new Error(`aws kms get-public-key failed: ${stderr}`);
  }
  const response = JSON.parse(raw);
  if (response.KeySpec && response.KeySpec !== "ECC_SECG_P256K1") {
    throw new Error(`KMS key spec is ${response.KeySpec}; Ethereum needs ECC_SECG_P256K1`);
  }
  if (response.KeyUsage && response.KeyUsage !== "SIGN_VERIFY") {
    throw new Error(`KMS key usage is ${response.KeyUsage}; it must be SIGN_VERIFY`);
  }
  return { publicKeyBase64: response.PublicKey, keyArn: response.KeyId };
}

function main() {
  const args = parseArgs(process.argv.slice(2));
  if (args.help || (!args.key && !args.publicKeyBase64)) {
    console.log("Usage: node scripts/custody/kms-eth-address.mjs --key alias/helium-eth-hot [--region ap-southeast-2]");
    console.log("   or: node scripts/custody/kms-eth-address.mjs --public-key-base64 <base64 DER>");
    process.exit(args.help ? 0 : 1);
  }
  let publicKeyBase64 = args.publicKeyBase64;
  let keyArn;
  if (!publicKeyBase64) {
    ({ publicKeyBase64, keyArn } = fetchKmsPublicKey(args.key, args.region));
  }
  const { address, compressedPublicKeyHex } = ethAddressFromSpkiDer(Buffer.from(publicKeyBase64, "base64"));
  if (keyArn) console.log(`KMS key ARN:            ${keyArn}`);
  console.log(`ETH address:            ${address}`);
  console.log(`Compressed public key:  ${compressedPublicKeyHex}`);
  console.log("");
  console.log(`Put this in .env:       HELIUM_ETH_CUSTODY_ADDRESS=${address}`);
  console.log("Paste the compressed public key into Admin -> Custody & Ops -> Bootstrap custody key -> Public Key Hex.");
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  try {
    main();
  } catch (error) {
    console.error(`Error: ${error.message}`);
    process.exit(1);
  }
}
