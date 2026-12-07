// Crypto helpers built only on WebCrypto (available in Workers).

const enc = new TextEncoder();

function b64decode(s: string): Uint8Array {
  const bin = atob(s);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}
function b64encode(b: ArrayBuffer | Uint8Array): string {
  const u = b instanceof Uint8Array ? b : new Uint8Array(b);
  let s = "";
  for (let i = 0; i < u.length; i++) s += String.fromCharCode(u[i]);
  return btoa(s);
}

export function hex(buf: ArrayBuffer): string {
  return [...new Uint8Array(buf)].map((x) => x.toString(16).padStart(2, "0")).join("");
}

export async function sha256Hex(s: string): Promise<string> {
  return hex(await crypto.subtle.digest("SHA-256", enc.encode(s)));
}

/** Deterministic JSON: object keys sorted, arrays in order, compact. Used for signing. */
export function canonical(value: unknown): string {
  if (value === null || typeof value !== "object") return JSON.stringify(value);
  if (Array.isArray(value)) return "[" + value.map(canonical).join(",") + "]";
  const obj = value as Record<string, unknown>;
  const keys = Object.keys(obj).sort();
  return "{" + keys.map((k) => JSON.stringify(k) + ":" + canonical(obj[k])).join(",") + "}";
}

/** Sign bytes with an ECDSA P-256 private key (PKCS8 DER, base64). Returns base64 of the raw (r||s) signature. */
export async function signConfig(privDerB64: string, message: string): Promise<string> {
  const key = await crypto.subtle.importKey(
    "pkcs8",
    b64decode(privDerB64),
    { name: "ECDSA", namedCurve: "P-256" },
    false,
    ["sign"],
  );
  const sig = await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, key, enc.encode(message));
  // Convert raw r||s (WebCrypto output) to DER so Android's java.security can verify it.
  return b64encode(rawToDer(new Uint8Array(sig)));
}

/** ECDSA raw signature (64 bytes r||s) -> ASN.1 DER, which Android's "SHA256withECDSA" expects. */
function rawToDer(raw: Uint8Array): Uint8Array {
  const r = trim(raw.slice(0, 32));
  const s = trim(raw.slice(32, 64));
  const seqLen = 2 + r.length + 2 + s.length;
  const out = new Uint8Array(2 + seqLen);
  let i = 0;
  out[i++] = 0x30; out[i++] = seqLen;
  out[i++] = 0x02; out[i++] = r.length; out.set(r, i); i += r.length;
  out[i++] = 0x02; out[i++] = s.length; out.set(s, i); i += s.length;
  return out;
}
function trim(b: Uint8Array): Uint8Array {
  let i = 0;
  while (i < b.length - 1 && b[i] === 0) i++;
  let v = b.slice(i);
  if (v[0] & 0x80) { const p = new Uint8Array(v.length + 1); p.set(v, 1); v = p; } // keep it positive
  return v;
}

// --- Passwords (PBKDF2-HMAC-SHA256), format: pbkdf2$iters$saltB64$hashB64 ---

// Cloudflare Workers allow at most 100,000 PBKDF2 iterations.
export async function hashPassword(password: string, iters = 100000): Promise<string> {
  const salt = crypto.getRandomValues(new Uint8Array(16));
  const dk = await pbkdf2(password, salt, iters);
  return `pbkdf2$${iters}$${b64encode(salt)}$${b64encode(dk)}`;
}

export async function verifyPassword(password: string, stored: string): Promise<boolean> {
  const [scheme, itersStr, saltB64, hashB64] = stored.split("$");
  if (scheme !== "pbkdf2") return false;
  const dk = await pbkdf2(password, b64decode(saltB64), parseInt(itersStr, 10));
  return timingSafeEqual(new Uint8Array(dk), b64decode(hashB64));
}

async function pbkdf2(password: string, salt: Uint8Array, iters: number): Promise<ArrayBuffer> {
  const key = await crypto.subtle.importKey("raw", enc.encode(password), "PBKDF2", false, ["deriveBits"]);
  return crypto.subtle.deriveBits({ name: "PBKDF2", salt, iterations: iters, hash: "SHA-256" }, key, 256);
}

export function timingSafeEqual(a: Uint8Array, b: Uint8Array): boolean {
  if (a.length !== b.length) return false;
  let d = 0;
  for (let i = 0; i < a.length; i++) d |= a[i] ^ b[i];
  return d === 0;
}

export function randomToken(bytes = 32): string {
  return b64url(crypto.getRandomValues(new Uint8Array(bytes)));
}
function b64url(b: Uint8Array): string {
  return b64encode(b).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

/** Stable 0..99 bucket for staged rollouts, from an install id. */
export async function rolloutBucket(installId: string): Promise<number> {
  const h = await crypto.subtle.digest("SHA-256", enc.encode("rollout:" + installId));
  return new Uint8Array(h)[0] % 100;
}
