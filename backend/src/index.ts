// AOD Lyrics backend — Cloudflare Worker.
// Client API (/v1/*) for the Android app, admin API (/admin/*) for the dashboard, and a daily
// cron that applies data-retention. Config served to the app is ECDSA-signed so a tampered or
// spoofed config is rejected on the device.

import { neon } from "@neondatabase/serverless";
import {
  canonical, signConfig, sha256Hex, hashPassword, verifyPassword,
  randomToken, rolloutBucket,
} from "./crypto";

export interface Env {
  DATABASE_URL: string;
  CONFIG_PRIV_DER_B64: string; // ECDSA P-256 private key (PKCS8 DER base64), set as a secret
  DEVICE_TOKEN_SECRET: string; // HMAC secret for device tokens, set as a secret
  ASSETS: Fetcher;
  APP_PACKAGE: string;
}

// The neon() HTTP client; typed loosely since we only use the tagged-template form.
type SQL = any;

const JSON_HEADERS = { "content-type": "application/json; charset=utf-8" };
const ROLES = ["viewer", "editor", "owner"] as const;
type Role = (typeof ROLES)[number];
function roleAtLeast(have: string, need: Role): boolean {
  return ROLES.indexOf(have as Role) >= ROLES.indexOf(need);
}

function json(data: unknown, status = 200, extra: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(data), { status, headers: { ...JSON_HEADERS, ...extra } });
}
function err(status: number, message: string): Response {
  return json({ error: message }, status);
}

export default {
  async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    const url = new URL(request.url);
    const path = url.pathname;
    try {
      if (path === "/v1/health") return json({ ok: true, time: new Date().toISOString() });
      if (path.startsWith("/v1/")) return await clientApi(request, env, url, path);
      if (path.startsWith("/admin/api/")) return await adminApi(request, env, url, path);
      // Everything else: the dashboard (static assets).
      return env.ASSETS.fetch(request);
    } catch (e: any) {
      return err(500, "server_error: " + (e?.message ?? String(e)));
    }
  },

  // Daily retention + housekeeping.
  async scheduled(_event: ScheduledEvent, env: Env, _ctx: ExecutionContext): Promise<void> {
    await runRetention(env);
  },
};

async function runRetention(env: Env): Promise<void> {
  const sql = neon(env.DATABASE_URL);
  const r = (await sql`SELECT value FROM settings WHERE key='retention'`)[0]?.value ?? {};
  const telDays = r.telemetry_days ?? 90;
  const crashDays = r.crash_days ?? 180;
  const staleDays = r.install_stale_days ?? 365;
  await sql`DELETE FROM telemetry_events WHERE received_at < now() - make_interval(days => ${telDays})`;
  await sql`DELETE FROM crash_reports WHERE received_at < now() - make_interval(days => ${crashDays})`;
  await sql`UPDATE installs SET deleted_at = now() WHERE deleted_at IS NULL AND last_seen_at < now() - make_interval(days => ${staleDays})`;
  await sql`DELETE FROM admin_sessions WHERE expires_at < now()`;
  await sql`INSERT INTO audit_logs(admin_email, action, target, detail) VALUES ('system','retention.run','', ${JSON.stringify({ telDays, crashDays, staleDays })})`;
}

// ---------------------------------------------------------------------------
// Client API
// ---------------------------------------------------------------------------

async function clientApi(request: Request, env: Env, url: URL, path: string): Promise<Response> {
  const sql = neon(env.DATABASE_URL);
  const method = request.method;

  // Register / refresh an install. The app generates its own random install_id.
  if (path === "/v1/register" && method === "POST") {
    const b = await readJson(request);
    const id = asUuid(b.install_id);
    if (!id) return err(400, "install_id (uuid) required");
    await sql`
      INSERT INTO installs (install_id, app_version, app_version_code, os_version, sdk_int, kernel_version,
                            manufacturer, model, arch, timezone, locale, network_type, battery_optimized,
                            consent_version, consent_at, consent_diagnostics, consent_account, last_seen_at)
      VALUES (${id}, ${s(b.app_version)}, ${i(b.app_version_code)}, ${s(b.os_version)}, ${i(b.sdk_int)}, ${s(b.kernel_version)},
              ${s(b.manufacturer)}, ${s(b.model)}, ${s(b.arch)}, ${s(b.timezone)}, ${s(b.locale)}, ${s(b.network_type)}, ${bn(b.battery_optimized)},
              ${i(b.consent_version) ?? 0}, ${b.consent_version ? new Date().toISOString() : null}, ${bl(b.consent_diagnostics)}, ${bl(b.consent_account)}, now())
      ON CONFLICT (install_id) DO UPDATE SET
        app_version = EXCLUDED.app_version, app_version_code = EXCLUDED.app_version_code,
        os_version = EXCLUDED.os_version, sdk_int = EXCLUDED.sdk_int, kernel_version = EXCLUDED.kernel_version,
        manufacturer = EXCLUDED.manufacturer, model = EXCLUDED.model, arch = EXCLUDED.arch,
        timezone = EXCLUDED.timezone, locale = EXCLUDED.locale, network_type = EXCLUDED.network_type,
        battery_optimized = EXCLUDED.battery_optimized, last_seen_at = now()`;
    await sql`UPDATE installs SET device_extra = ${deviceExtra(b.extra)}::jsonb WHERE install_id = ${id}`;
    await saveNetwork(sql, id, request);
    const token = await deviceToken(env, id);
    return json({ ok: true, device_token: token });
  }

  // Everything below needs a valid device token tied to the install id.
  const auth = await requireDevice(request, env, url);
  if ("error" in auth) return err(401, auth.error);
  const id = auth.installId;
  await sql`UPDATE installs SET last_seen_at = now() WHERE install_id = ${id}`;
  await saveNetwork(sql, id, request);

  if (path === "/v1/config" && method === "GET") {
    const row = (await sql`SELECT version, doc, signature FROM config_versions WHERE status='published' ORDER BY version DESC LIMIT 1`)[0];
    if (!row) return json({ version: 0, config: null });
    await sql`UPDATE installs SET last_config_version = ${row.version} WHERE install_id = ${id}`;
    // Serve the exact canonical bytes that were signed, so the device verifies over them directly.
    return json({ version: row.version, config: canonical(row.doc), signature: row.signature });
  }

  if (path === "/v1/update" && method === "GET") {
    const code = i(url.searchParams.get("code")) ?? 0;
    const decision = await updateFor(sql, id, code);
    return json(decision);
  }

  if (path === "/v1/consent" && method === "POST") {
    const b = await readJson(request);
    await sql`UPDATE installs SET consent_version = ${i(b.consent_version) ?? 0}, consent_at = now(),
      consent_diagnostics = ${bl(b.diagnostics)}, consent_account = ${bl(b.account)}
      WHERE install_id = ${id}`;
    return json({ ok: true });
  }

  if (path === "/v1/telemetry" && method === "POST") {
    // Server-side consent gate: drop diagnostics unless this install consented.
    const consent = (await sql`SELECT consent_diagnostics FROM installs WHERE install_id = ${id}`)[0];
    if (!consent?.consent_diagnostics) return json({ ok: true, stored: 0, note: "diagnostics not consented" });
    const b = await readJson(request);
    const events: any[] = Array.isArray(b.events) ? b.events.slice(0, 200) : [];
    let stored = 0;
    for (const ev of events) {
      if (!ev || typeof ev.kind !== "string") continue;
      await sql`INSERT INTO telemetry_events (install_id, client_at, kind, app_version, payload)
        VALUES (${id}, ${ts(ev.at)}, ${ev.kind.slice(0, 64)}, ${s(ev.app_version)}, ${redact(ev.payload)})`;
      stored++;
    }
    return json({ ok: true, stored });
  }

  // The person asks for their data to be deleted. The app can only FILE a request: nothing is
  // deleted here. An owner reviews it in the dashboard and approves (deletes) or rejects it.
  // One open request per install, so repeated taps can't flood the queue.
  if (path === "/v1/forget" && method === "POST") {
    const open = await sql`SELECT id FROM deletion_requests WHERE install_id = ${id} AND status = 'pending' LIMIT 1`;
    if (open.length) return json({ ok: true, status: "pending", request_id: open[0].id });
    const r = await sql`INSERT INTO deletion_requests(install_id) VALUES (${id}) RETURNING id`;
    return json({ ok: true, status: "pending", request_id: r[0].id });
  }

  // Location is no longer collected. Versions up to 1.1.1 still send it: thank them, so they don't
  // keep trying, and throw it away without reading it.
  if (path === "/v1/location" && method === "POST") return json({ ok: true });

  if (path === "/v1/crash" && method === "POST") {
    const b = await readJson(request);
    const fp = await sha256Hex((b.message ?? "") + "|" + firstFrames(b.stacktrace));
    await sql`INSERT INTO crash_reports (install_id, client_at, app_version, app_version_code, sdk_int, manufacturer, model, kind, message, stacktrace, fingerprint)
      VALUES (${id}, ${ts(b.at)}, ${s(b.app_version)}, ${i(b.app_version_code)}, ${i(b.sdk_int)}, ${s(b.manufacturer)}, ${s(b.model)},
              ${s(b.kind) ?? "crash"}, ${clip(b.message, 2000)}, ${clip(b.stacktrace, 16000)}, ${fp})`;
    return json({ ok: true });
  }

  return err(404, "not_found");
}

// Every change of a rollout adds a row to deployments, so only a release's newest row counts:
// an older one would keep offering a release whose rollout was lowered or stopped.
async function updateFor(sql: SQL, installId: string, currentCode: number) {
  const dep = (await sql`
    SELECT r.version_name, r.version_code, r.apk_url, r.mandatory, d.rollout_percent, d.min_supported_version_code
    FROM app_releases r JOIN LATERAL (
      SELECT * FROM deployments WHERE release_id = r.id ORDER BY id DESC LIMIT 1) d ON true
    WHERE d.status='published' ORDER BY r.version_code DESC LIMIT 1`)[0];
  if (!dep) return { update_available: false };
  const minPolicy = (await sql`SELECT value FROM settings WHERE key='version_policy'`)[0]?.value ?? {};
  const minSupported = Math.max(dep.min_supported_version_code ?? 0, minPolicy.min_supported_code ?? 0);
  const bucket = await rolloutBucket(installId);
  const inRollout = bucket < (dep.rollout_percent ?? 0);
  const newer = dep.version_code > currentCode;
  return {
    update_available: newer && inRollout,
    latest_version: dep.version_name,
    latest_code: dep.version_code,
    apk_url: dep.apk_url,
    mandatory: dep.mandatory || currentCode < minSupported,
    min_supported_code: minSupported,
  };
}

// ---------------------------------------------------------------------------
// Admin API
// ---------------------------------------------------------------------------

async function adminApi(request: Request, env: Env, url: URL, path: string): Promise<Response> {
  const sql = neon(env.DATABASE_URL);
  const p = path.replace("/admin/api", "");
  const method = request.method;

  if (p === "/login" && method === "POST") {
    const b = await readJson(request);
    const u = (await sql`SELECT * FROM admin_users WHERE email = ${String(b.email ?? "").toLowerCase()} AND active`)[0];
    if (!u || !(await verifyPassword(String(b.password ?? ""), u.password_hash))) {
      return err(401, "invalid email or password");
    }
    const token = randomToken();
    const th = await sha256Hex(token);
    await sql`INSERT INTO admin_sessions (token_hash, admin_id, expires_at) VALUES (${th}, ${u.id}, now() + interval '7 days')`;
    await sql`UPDATE admin_users SET last_login_at = now() WHERE id = ${u.id}`;
    await audit(sql, u, "admin.login", "", {}, request);
    return json({ ok: true, token, role: u.role, email: u.email });
  }

  const admin = await requireAdmin(request, env, sql, url);
  if ("error" in admin) return err(401, admin.error);
  const me = admin.user;

  if (p === "/me") return json({ email: me.email, role: me.role });

  if (p === "/logout" && method === "POST") {
    const t = bearer(request) ?? url.searchParams.get("token") ?? "";
    await sql`DELETE FROM admin_sessions WHERE token_hash = ${await sha256Hex(t)}`;
    return json({ ok: true });
  }

  if (p === "/overview" && method === "GET") {
    const totals = (await sql`SELECT
      (SELECT count(*) FROM installs WHERE deleted_at IS NULL) AS installs,
      (SELECT count(*) FROM installs WHERE deleted_at IS NULL AND last_seen_at > now() - interval '7 days') AS active_7d,
      (SELECT count(*) FROM installs WHERE deleted_at IS NULL AND last_seen_at > now() - interval '1 day') AS active_1d,
      (SELECT count(*) FROM crash_reports WHERE received_at > now() - interval '7 days') AS crashes_7d,
      (SELECT count(*) FROM telemetry_events WHERE received_at > now() - interval '1 day') AS events_1d`)[0];
    const byVersion = await sql`SELECT app_version, count(*) AS n FROM installs WHERE deleted_at IS NULL GROUP BY app_version ORDER BY n DESC`;
    const byBrand = await sql`SELECT manufacturer, count(*) AS n FROM installs WHERE deleted_at IS NULL GROUP BY manufacturer ORDER BY n DESC LIMIT 12`;
    const bySdk = await sql`SELECT sdk_int, count(*) AS n FROM installs WHERE deleted_at IS NULL GROUP BY sdk_int ORDER BY sdk_int`;
    // What changes under the app: Android versions, security patches, phone builds, kernels.
    const byAndroid = await sql`SELECT CASE WHEN manufacturer = 'Apple' THEN 'iOS ' || coalesce(os_version,'?')
        ELSE 'Android ' || coalesce(os_version,'?') || ' (API ' || coalesce(sdk_int::text,'?') || ')' END AS k, count(*) AS n
      FROM installs WHERE deleted_at IS NULL GROUP BY 1 ORDER BY n DESC LIMIT 15`;
    const byPatch = await sql`SELECT coalesce(device_extra->>'security_patch','unknown') AS k, count(*) AS n
      FROM installs WHERE deleted_at IS NULL GROUP BY 1 ORDER BY 1 DESC LIMIT 20`;
    const byBuild = await sql`SELECT coalesce(manufacturer,'') || ' ' || coalesce(device_extra->>'build','unknown') AS k, count(*) AS n
      FROM installs WHERE deleted_at IS NULL GROUP BY 1 ORDER BY n DESC LIMIT 20`;
    const byKernel = await sql`SELECT coalesce(split_part(kernel_version,'-',1),'unknown') AS k, count(*) AS n
      FROM installs WHERE deleted_at IS NULL GROUP BY 1 ORDER BY n DESC LIMIT 15`;
    const byModel = await sql`SELECT coalesce(manufacturer,'') || ' ' || coalesce(model,'') AS k, count(*) AS n
      FROM installs WHERE deleted_at IS NULL GROUP BY 1 ORDER BY n DESC LIMIT 20`;
    return json({ totals, byVersion, byBrand, bySdk, byAndroid, byPatch, byBuild, byKernel, byModel });
  }

  if (p === "/installs" && method === "GET") {
    const q = "%" + (url.searchParams.get("q") ?? "") + "%";
    const rows = await sql`SELECT * FROM installs
      WHERE deleted_at IS NULL AND (manufacturer ILIKE ${q} OR model ILIKE ${q} OR app_version ILIKE ${q}
        OR install_id::text ILIKE ${q} OR coalesce(ip,'') ILIKE ${q} OR coalesce(ip_isp,'') ILIKE ${q})
      ORDER BY last_seen_at DESC LIMIT 200`;
    return json({ installs: rows });
  }

  if (p.startsWith("/install/") && method === "GET") {
    const id = asUuid(p.split("/")[2]);
    if (!id) return err(400, "bad id");
    const install = (await sql`SELECT * FROM installs WHERE install_id = ${id}`)[0];
    const events = await sql`SELECT received_at, kind, app_version, payload FROM telemetry_events WHERE install_id = ${id} ORDER BY received_at DESC LIMIT 100`;
    const crashes = await sql`SELECT received_at, app_version, message, fingerprint FROM crash_reports WHERE install_id = ${id} ORDER BY received_at DESC LIMIT 50`;
    return json({ install, events, crashes });
  }

  if (p === "/crashes" && method === "GET") {
    const rows = await sql`SELECT fingerprint, count(*) AS n, max(received_at) AS last_seen, max(app_version) AS app_version,
      (array_agg(message ORDER BY received_at DESC))[1] AS message FROM crash_reports GROUP BY fingerprint ORDER BY last_seen DESC LIMIT 100`;
    return json({ crashes: rows });
  }

  if (p === "/flags" && method === "GET") {
    return json({ flags: await sql`SELECT * FROM feature_flags ORDER BY key` });
  }
  if (p === "/flags" && method === "PUT") {
    if (!roleAtLeast(me.role, "editor")) return err(403, "editor role required");
    const b = await readJson(request);
    await sql`UPDATE feature_flags SET default_value = ${JSON.stringify(b.value)}, updated_at = now() WHERE key = ${b.key}`;
    await audit(sql, me, "flag.update", b.key, { value: b.value }, request);
    return json({ ok: true });
  }

  if (p === "/settings" && method === "GET") {
    const rows = await sql`SELECT key, value FROM settings WHERE key NOT IN ('admin_api_key_sha256','config_pub_der_b64')`;
    return json({ settings: Object.fromEntries(rows.map((r: any) => [r.key, r.value])) });
  }
  if (p === "/settings" && method === "PUT") {
    if (!roleAtLeast(me.role, "editor")) return err(403, "editor role required");
    const b = await readJson(request);
    if (b.key === "admin_api_key_sha256" || b.key === "config_pub_der_b64") return err(403, "protected key");
    if (b.key === "endpoints" && !validEndpoints(b.value)) return err(400, "endpoints must be https trusted hosts");
    await sql`INSERT INTO settings(key, value) VALUES (${b.key}, ${JSON.stringify(b.value)})
      ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()`;
    await audit(sql, me, "settings.update", b.key, { value: b.value }, request);
    return json({ ok: true });
  }

  if (p === "/config/versions" && method === "GET") {
    return json({ versions: await sql`SELECT version, status, note, created_at, published_at FROM config_versions ORDER BY version DESC LIMIT 50` });
  }

  if (p === "/publish" && method === "POST") {
    if (!roleAtLeast(me.role, "editor")) return err(403, "editor role required");
    const b = await readJson(request);
    const doc = await buildConfigDoc(sql);
    const nextV = ((await sql`SELECT coalesce(max(version),0) AS v FROM config_versions`)[0].v as number) + 1;
    const sig = await signConfig(env.CONFIG_PRIV_DER_B64, canonical(doc));
    await sql`UPDATE config_versions SET status='archived' WHERE status='published'`;
    await sql`INSERT INTO config_versions(version, status, doc, signature, signing_key_id, created_by, published_at, note)
      VALUES (${nextV}, 'published', ${JSON.stringify(doc)}, ${sig}, 'ecdsa-p256-1', ${me.id}, now(), ${clip(b.note, 300)})`;
    await audit(sql, me, "config.publish", "v" + nextV, { note: b.note }, request);
    return json({ ok: true, version: nextV });
  }

  if (p === "/config/rollback" && method === "POST") {
    if (!roleAtLeast(me.role, "editor")) return err(403, "editor role required");
    const b = await readJson(request);
    const old = (await sql`SELECT doc FROM config_versions WHERE version = ${i(b.version)}`)[0];
    if (!old) return err(404, "no such version");
    const nextV = ((await sql`SELECT coalesce(max(version),0) AS v FROM config_versions`)[0].v as number) + 1;
    const sig = await signConfig(env.CONFIG_PRIV_DER_B64, canonical(old.doc));
    await sql`UPDATE config_versions SET status='archived' WHERE status='published'`;
    await sql`INSERT INTO config_versions(version, status, doc, signature, signing_key_id, created_by, published_at, note)
      VALUES (${nextV}, 'published', ${JSON.stringify(old.doc)}, ${sig}, 'ecdsa-p256-1', ${me.id}, now(), ${"rollback to v" + b.version})`;
    await audit(sql, me, "config.rollback", "v" + b.version + "->v" + nextV, {}, request);
    return json({ ok: true, version: nextV });
  }

  if (p === "/releases" && method === "GET") {
    return json({ releases: await sql`SELECT r.*, d.status AS deploy_status, d.rollout_percent FROM app_releases r
      LEFT JOIN LATERAL (SELECT * FROM deployments WHERE release_id = r.id ORDER BY id DESC LIMIT 1) d ON true
      ORDER BY r.version_code DESC` });
  }
  if (p === "/releases" && method === "POST") {
    if (!roleAtLeast(me.role, "editor")) return err(403, "editor role required");
    const b = await readJson(request);
    if (!VERSION_NAME.test(b.version_name ?? "")) return err(400, "version_name must be a plain version, like 1.2.3");
    if (!/^https:\/\//.test(b.apk_url ?? "")) return err(400, "apk_url must be https");
    await sql`INSERT INTO app_releases(version_name, version_code, min_sdk, apk_url, apk_sha256, signing_cert_sha256, notes, mandatory)
      VALUES (${b.version_name}, ${i(b.version_code)}, ${i(b.min_sdk) ?? 26}, ${b.apk_url}, ${s(b.apk_sha256)}, ${s(b.signing_cert_sha256)}, ${s(b.notes)}, ${bl(b.mandatory)})
      ON CONFLICT (version_name) DO NOTHING`;
    await audit(sql, me, "release.add", b.version_name, {}, request);
    return json({ ok: true });
  }

  if (p === "/deploy" && method === "POST") {
    if (!roleAtLeast(me.role, "editor")) return err(403, "editor role required");
    const b = await readJson(request);
    const rel = (await sql`SELECT id FROM app_releases WHERE version_name = ${b.version_name}`)[0];
    if (!rel) return err(404, "no such release");
    const pct = Math.max(0, Math.min(100, i(b.rollout_percent) ?? 0));
    const status = b.status === "published" ? "published" : "staged";
    await sql`INSERT INTO deployments(release_id, status, rollout_percent, min_supported_version_code)
      VALUES (${rel.id}, ${status}, ${pct}, ${i(b.min_supported_version_code)})`;
    await audit(sql, me, "deploy.update", b.version_name, { pct, status }, request);
    return json({ ok: true });
  }

  if (p === "/audit" && method === "GET") {
    return json({ audit: await sql`SELECT created_at, admin_email, action, target, detail FROM audit_logs ORDER BY created_at DESC LIMIT 200` });
  }

  if (p === "/users" && method === "GET") {
    return json({ users: await sql`SELECT id, email, role, active, created_at, last_login_at FROM admin_users ORDER BY id` });
  }
  if (p === "/users" && method === "POST") {
    if (me.role !== "owner") return err(403, "owner role required");
    const b = await readJson(request);
    if (!ROLES.includes(b.role)) return err(400, "bad role");
    const email = String(b.email ?? "").toLowerCase();
    if (!email) return err(400, "email required");
    const password = String(b.password ?? "");
    const known = (await sql`SELECT id FROM admin_users WHERE email = ${email}`)[0];
    if (!known && !password) return err(400, "password required for a new administrator");
    if (password) {
      await sql`INSERT INTO admin_users(email, password_hash, role) VALUES (${email}, ${await hashPassword(password)}, ${b.role})
        ON CONFLICT (email) DO UPDATE SET password_hash = EXCLUDED.password_hash, role = EXCLUDED.role, active = true`;
      // A new password ends the sessions opened with the old one.
      if (known) await sql`DELETE FROM admin_sessions WHERE admin_id = ${known.id}`;
    } else {
      await sql`UPDATE admin_users SET role = ${b.role}, active = true WHERE id = ${known.id}`;
    }
    await audit(sql, me, known ? "user.update" : "user.add", email, { role: b.role, password_changed: !!password }, request);
    return json({ ok: true });
  }

  // ---- Data deletion requests (filed by the app, carried out only by an owner) ----
  if (p === "/deletion-requests" && method === "GET") {
    return json({ requests: await sql`SELECT d.id, d.install_id, d.status, d.requested_at, d.handled_at, d.handled_by_email, d.note,
        i.app_version, i.manufacturer, i.model, i.last_seen_at
      FROM deletion_requests d LEFT JOIN installs i ON i.install_id = d.install_id
      ORDER BY (d.status = 'pending') DESC, d.requested_at DESC LIMIT 300` });
  }
  const dm = p.match(/^\/deletion-requests\/(\d+)\/(approve|reject)$/);
  if (dm && method === "POST") {
    if (me.role !== "owner") return err(403, "owner role required");
    const rid = Number(dm[1]), action = dm[2];
    const b = await readJson(request).catch(() => ({}));
    const rows = await sql`SELECT install_id, status FROM deletion_requests WHERE id = ${rid}`;
    if (!rows.length) return err(404, "no such request");
    if (rows[0].status !== "pending") return err(409, "already " + rows[0].status);
    const inst = rows[0].install_id;
    if (action === "approve") {
      await sql`DELETE FROM telemetry_events WHERE install_id = ${inst}`;
      await sql`DELETE FROM crash_reports WHERE install_id = ${inst}`;
      await sql`DELETE FROM installs WHERE install_id = ${inst}`;
    }
    const status = action === "approve" ? "deleted" : "rejected";
    await sql`UPDATE deletion_requests SET status = ${status}, handled_at = now(), handled_by_email = ${me.email},
      note = ${String(b?.note ?? "").slice(0, 500)} WHERE id = ${rid}`;
    await audit(sql, me, "deletion." + status, String(inst), { request_id: rid }, request);
    return json({ ok: true, status });
  }

  if (p === "/retention/run" && method === "POST") {
    if (!roleAtLeast(me.role, "editor")) return err(403, "editor role required");
    await runRetention(env);
    await audit(sql, me, "retention.run", "", {}, request);
    return json({ ok: true });
  }

  return err(404, "not_found");
}

// The config document the app downloads and verifies. Everything security-relevant lives here.
async function buildConfigDoc(sql: SQL) {
  const flags = await sql`SELECT key, default_value FROM feature_flags ORDER BY key`;
  const settingRows = await sql`SELECT key, value FROM settings WHERE key IN ('branding','endpoints','maintenance','version_policy','telemetry','sync','content','permissions')`;
  const settings: Record<string, any> = Object.fromEntries(settingRows.map((r: any) => [r.key, r.value]));
  return {
    schema: 1,
    issued_at: new Date().toISOString(),
    flags: Object.fromEntries(flags.map((f: any) => [f.key, f.default_value])),
    branding: settings.branding ?? {},
    endpoints: settings.endpoints ?? {},
    maintenance: settings.maintenance ?? { on: false },
    version_policy: settings.version_policy ?? {},
    telemetry: settings.telemetry ?? {},
    sync: settings.sync ?? {},
    content: settings.content ?? {},
    permissions: settings.permissions ?? {},
  };
}

// ---------------------------------------------------------------------------
// Auth helpers
// ---------------------------------------------------------------------------

async function deviceToken(env: Env, installId: string): Promise<string> {
  const mac = await hmac(env.DEVICE_TOKEN_SECRET, installId);
  return installId + "." + mac;
}
async function requireDevice(request: Request, env: Env, url: URL): Promise<{ installId: string } | { error: string }> {
  const t = bearer(request) ?? url.searchParams.get("install_id") ?? "";
  // Accept either a full device token (id.mac) or, for register-adjacent GETs, id+token param.
  const token = request.headers.get("x-device-token") ?? t;
  const [id, mac] = token.split(".");
  if (!asUuid(id) || !mac) return { error: "device token required" };
  const expect = await hmac(env.DEVICE_TOKEN_SECRET, id);
  if (expect !== mac) return { error: "bad device token" };
  return { installId: id };
}

async function requireAdmin(request: Request, env: Env, sql: SQL, url: URL): Promise<{ user: any } | { error: string }> {
  // Bearer session token, or the automation API key (x-api-key).
  const apiKey = request.headers.get("x-api-key");
  if (apiKey) {
    const want = (await sql`SELECT value FROM settings WHERE key='admin_api_key_sha256'`)[0]?.value;
    if (want && (await sha256Hex(apiKey)) === want) {
      return { user: { id: null, email: "api", role: "owner" } };
    }
    return { error: "bad api key" };
  }
  const t = bearer(request) ?? url.searchParams.get("token") ?? "";
  if (!t) return { error: "login required" };
  const row = (await sql`SELECT u.* FROM admin_sessions se JOIN admin_users u ON u.id = se.admin_id
    WHERE se.token_hash = ${await sha256Hex(t)} AND se.expires_at > now() AND u.active`)[0];
  if (!row) return { error: "session expired" };
  return { user: row };
}

function bearer(request: Request): string | null {
  const h = request.headers.get("authorization");
  return h?.startsWith("Bearer ") ? h.slice(7) : null;
}
async function hmac(secret: string, msg: string): Promise<string> {
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(msg));
  return [...new Uint8Array(sig)].map((x) => x.toString(16).padStart(2, "0")).join("");
}

async function audit(sql: SQL, me: any, action: string, target: string, detail: any, request: Request) {
  await sql`INSERT INTO audit_logs(admin_id, admin_email, action, target, detail, ip)
    VALUES (${me.id ?? null}, ${me.email}, ${action}, ${target}, ${JSON.stringify(detail)}, ${request.headers.get("cf-connecting-ip") ?? ""})`;
}

// ---------------------------------------------------------------------------
// Small helpers
// ---------------------------------------------------------------------------

async function readJson(request: Request): Promise<any> {
  try { return await request.json(); } catch { return {}; }
}
/** The connection's IP address and internet provider. Disclosed in the app's Terms & Privacy. */
async function saveNetwork(sql: SQL, id: string, request: Request) {
  const cf: any = (request as any).cf ?? {};
  const ip = request.headers.get("cf-connecting-ip") ?? "";
  await sql`UPDATE installs SET ip = ${ip || null}, ip_isp = ${s(cf.asOrganization)}, ip_asn = ${i(cf.asn)}, ip_updated_at = now()
    WHERE install_id = ${id}`;
}

function s(v: any): string | null { return v == null ? null : String(v).slice(0, 400); }
function i(v: any): number | null { const n = parseInt(v, 10); return Number.isFinite(n) ? n : null; }
function bl(v: any): boolean { return v === true || v === "true"; }
function bn(v: any): boolean | null { return v == null ? null : bl(v); }
function ts(v: any): string | null { if (!v) return null; const d = new Date(v); return isNaN(d.getTime()) ? null : d.toISOString(); }
function clip(v: any, n: number): string | null { return v == null ? null : String(v).slice(0, n); }
function asUuid(v: any): string | null {
  return typeof v === "string" && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(v) ? v.toLowerCase() : null;
}
const VERSION_NAME = /^[0-9A-Za-z][0-9A-Za-z.+_-]{0,39}$/;
/** The extra device facts as JSON of at most 4000 characters: facts that don't fit are left out whole. */
function deviceExtra(v: any): string {
  const kept: Record<string, unknown> = {};
  if (!v || typeof v !== "object" || Array.isArray(v)) return "{}";
  let size = 2;
  for (const [k, value] of Object.entries(v)) {
    const n = JSON.stringify({ [k]: value }).length;
    if (size + n > 4000) continue;
    kept[k] = value;
    size += n;
  }
  return JSON.stringify(kept);
}
function firstFrames(stack: any): string {
  return String(stack ?? "").split("\n").slice(0, 3).join("\n");
}
// Drop anything that looks like a precise identifier the device shouldn't be sending in telemetry.
const REDACT_KEYS = /pass|secret|token|email|phone|imei|serial|mac|ssn|lat|lon|latitude|longitude/i;
function redact(payload: any): string {
  const walk = (v: any): any => {
    if (Array.isArray(v)) return v.map(walk);
    if (v && typeof v === "object") {
      const o: any = {};
      for (const k of Object.keys(v)) o[k] = REDACT_KEYS.test(k) ? "[redacted]" : walk(v[k]);
      return o;
    }
    return v;
  };
  return JSON.stringify(walk(payload ?? {}));
}
function validEndpoints(v: any): boolean {
  const ok = (u: string) => /^https:\/\//.test(u);
  if (!v || typeof v !== "object") return false;
  for (const val of Object.values(v)) {
    if (typeof val === "string" && !ok(val)) return false;
    if (Array.isArray(val) && !val.every((x) => typeof x === "string" && ok(x))) return false;
  }
  return true;
}
