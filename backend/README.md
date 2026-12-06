# AOD Lyrics backend

Config, telemetry, update distribution and the admin dashboard for the AOD Lyrics app.
Cloudflare Worker + Neon Postgres. No data about end users is collected without their consent;
the app asks them to agree to the Terms & Privacy first and sensitive items are opt-in.

## Pieces
- `src/index.ts` — the Worker: client API (`/v1/*`), admin API (`/admin/api/*`), daily retention cron.
- `src/crypto.ts` — ECDSA config signing, PBKDF2 passwords, HMAC device tokens (WebCrypto only).
- `public/index.html` — the admin dashboard (served by the Worker).
- `schema.sql` — the database (already applied to the Neon project).
- `test/` — unit tests (`npm test`), including the sign-then-verify check the app relies on.

## Deploy
1. Node 18+ installed, and either `npx wrangler login` once or a `CLOUDFLARE_API_TOKEN` env var.
2. Double-click **`Deploy backend.bat`** (or run `deploy.ps1`). It installs deps, pushes the
   secrets from `AodLyrics-signing\backend-secrets.env`, and deploys.
3. Note the `https://aodlyrics-backend.<subdomain>.workers.dev` URL it prints. Put that URL in the
   app (`API_BASE` in `app/build.gradle.kts`) and in the admin login page.

## Admin
Login details are in `AodLyrics-signing\backend-admin.txt`. Roles: viewer < editor < owner.

## Security
- All config the app downloads is ECDSA-P256 signed; the app rejects anything that doesn't verify.
- Secrets (DB URL, signing key, device-token secret) live only as Worker secrets / in the signing folder.
- Admin API uses session tokens or an API key; every change is written to the audit log.
