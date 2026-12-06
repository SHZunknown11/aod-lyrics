import { describe, it, expect } from "vitest";
import { createPublicKey, verify as nodeVerify } from "node:crypto";
import { execSync } from "node:child_process";
import {
  canonical, signConfig, hashPassword, verifyPassword, sha256Hex, rolloutBucket,
} from "../src/crypto";

// A throwaway P-256 keypair for the test (PKCS8 + SPKI, both base64 DER).
function genKeypair() {
  const out = execSync(
    `node -e "const c=require('crypto');const{publicKey,privateKey}=c.generateKeyPairSync('ec',{namedCurve:'prime256v1'});` +
    `process.stdout.write(JSON.stringify({priv:privateKey.export({type:'pkcs8',format:'der'}).toString('base64'),pub:publicKey.export({type:'spki',format:'der'}).toString('base64')}))"`,
  ).toString();
  return JSON.parse(out) as { priv: string; pub: string };
}

describe("canonical JSON", () => {
  it("sorts object keys and is stable", () => {
    expect(canonical({ b: 1, a: 2 })).toBe('{"a":2,"b":1}');
    expect(canonical({ a: [{ z: 1, y: 2 }] })).toBe('{"a":[{"y":2,"z":1}]}');
  });
});

describe("config signing", () => {
  it("produces a DER signature the public key verifies (as Android does)", async () => {
    const { priv, pub } = genKeypair();
    const doc = { schema: 1, flags: { directions: true }, branding: { app_name: "AOD Lyrics" } };
    const msg = canonical(doc);
    const sigB64 = await signConfig(priv, msg);
    const pubKey = createPublicKey({ key: Buffer.from(pub, "base64"), format: "der", type: "spki" });
    const ok = nodeVerify("sha256", Buffer.from(msg), pubKey, Buffer.from(sigB64, "base64"));
    expect(ok).toBe(true);
    // A tampered message must fail.
    const bad = nodeVerify("sha256", Buffer.from(msg + " "), pubKey, Buffer.from(sigB64, "base64"));
    expect(bad).toBe(false);
  });
});

describe("passwords", () => {
  it("hashes and verifies, rejects wrong password", async () => {
    const h = await hashPassword("correct horse");
    expect(await verifyPassword("correct horse", h)).toBe(true);
    expect(await verifyPassword("wrong", h)).toBe(false);
  });
});

describe("misc", () => {
  it("sha256 hex is stable", async () => {
    expect(await sha256Hex("abc")).toBe("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
  });
  it("rollout bucket is in range and stable", async () => {
    const b = await rolloutBucket("11111111-2222-3333-4444-555555555555");
    expect(b).toBeGreaterThanOrEqual(0);
    expect(b).toBeLessThan(100);
    expect(await rolloutBucket("11111111-2222-3333-4444-555555555555")).toBe(b);
  });
});
