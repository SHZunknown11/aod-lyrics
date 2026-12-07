-- AOD Lyrics backend schema (Neon Postgres). Applied to project flat-bread-87162653.
-- Migrations are tracked in schema_migrations; bump the version when you change this file.
CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE TABLE IF NOT EXISTS schema_migrations (version integer PRIMARY KEY, applied_at timestamptz NOT NULL DEFAULT now());

CREATE TABLE installs (
  install_id uuid PRIMARY KEY,
  created_at timestamptz NOT NULL DEFAULT now(),
  last_seen_at timestamptz NOT NULL DEFAULT now(),
  app_version text, app_version_code integer,
  os_version text, sdk_int integer, kernel_version text,
  manufacturer text, model text, arch text, timezone text, locale text,
  cohort smallint NOT NULL DEFAULT 0,
  consent_version integer NOT NULL DEFAULT 0, consent_at timestamptz,
  consent_diagnostics boolean NOT NULL DEFAULT false,
  consent_location boolean NOT NULL DEFAULT false,
  consent_account boolean NOT NULL DEFAULT false,
  battery_optimized boolean, network_type text,
  last_config_version integer, blocked boolean NOT NULL DEFAULT false, deleted_at timestamptz);
CREATE INDEX installs_last_seen_idx ON installs(last_seen_at);
CREATE INDEX installs_app_version_idx ON installs(app_version);

CREATE TABLE telemetry_events (
  id bigserial PRIMARY KEY,
  install_id uuid NOT NULL REFERENCES installs(install_id) ON DELETE CASCADE,
  received_at timestamptz NOT NULL DEFAULT now(), client_at timestamptz,
  kind text NOT NULL, app_version text, payload jsonb NOT NULL DEFAULT '{}'::jsonb);
CREATE INDEX telemetry_install_idx ON telemetry_events(install_id, received_at DESC);
CREATE INDEX telemetry_kind_idx ON telemetry_events(kind, received_at DESC);

CREATE TABLE crash_reports (
  id bigserial PRIMARY KEY,
  install_id uuid REFERENCES installs(install_id) ON DELETE SET NULL,
  received_at timestamptz NOT NULL DEFAULT now(), client_at timestamptz,
  app_version text, app_version_code integer, sdk_int integer, manufacturer text, model text,
  kind text NOT NULL DEFAULT 'crash', message text, stacktrace text, fingerprint text,
  resolved boolean NOT NULL DEFAULT false);
CREATE INDEX crash_fingerprint_idx ON crash_reports(fingerprint, received_at DESC);

CREATE TABLE feature_flags (key text PRIMARY KEY, description text, type text NOT NULL DEFAULT 'bool',
  default_value jsonb NOT NULL DEFAULT 'false'::jsonb, updated_at timestamptz NOT NULL DEFAULT now());

CREATE TABLE app_releases (id bigserial PRIMARY KEY, version_name text NOT NULL UNIQUE,
  version_code integer NOT NULL UNIQUE, min_sdk integer NOT NULL DEFAULT 26, apk_url text NOT NULL,
  apk_sha256 text, signing_cert_sha256 text, notes text, mandatory boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now());

CREATE TABLE deployments (id bigserial PRIMARY KEY, release_id bigint NOT NULL REFERENCES app_releases(id),
  status text NOT NULL DEFAULT 'staged', rollout_percent integer NOT NULL DEFAULT 0 CHECK (rollout_percent BETWEEN 0 AND 100),
  min_supported_version_code integer, created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now());

CREATE TABLE config_versions (version integer PRIMARY KEY, status text NOT NULL DEFAULT 'draft',
  doc jsonb NOT NULL, signature text, signing_key_id text, created_by bigint,
  created_at timestamptz NOT NULL DEFAULT now(), published_at timestamptz, note text);

CREATE TABLE admin_users (id bigserial PRIMARY KEY, email text NOT NULL UNIQUE, password_hash text NOT NULL,
  role text NOT NULL DEFAULT 'viewer', active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(), last_login_at timestamptz);

CREATE TABLE admin_sessions (token_hash text PRIMARY KEY, admin_id bigint NOT NULL REFERENCES admin_users(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(), expires_at timestamptz NOT NULL);

CREATE TABLE audit_logs (id bigserial PRIMARY KEY, admin_id bigint REFERENCES admin_users(id) ON DELETE SET NULL,
  admin_email text, action text NOT NULL, target text, detail jsonb, ip text, created_at timestamptz NOT NULL DEFAULT now());
CREATE INDEX audit_created_idx ON audit_logs(created_at DESC);

CREATE TABLE settings (key text PRIMARY KEY, value jsonb NOT NULL, updated_at timestamptz NOT NULL DEFAULT now());

-- v3: data deletion requests. The app files them; only an owner can approve (delete) or reject.
CREATE TABLE IF NOT EXISTS deletion_requests (
  id bigserial PRIMARY KEY,
  install_id uuid NOT NULL,
  status text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','deleted','rejected')),
  requested_at timestamptz NOT NULL DEFAULT now(),
  handled_at timestamptz,
  handled_by_email text,
  note text
);
CREATE INDEX IF NOT EXISTS deletion_requests_pending ON deletion_requests(status, requested_at);

-- v4: connection details (IP and Cloudflare's IP-based location) and extra device facts.
ALTER TABLE installs ADD COLUMN IF NOT EXISTS ip text, ADD COLUMN IF NOT EXISTS ip_country text,
  ADD COLUMN IF NOT EXISTS ip_region text, ADD COLUMN IF NOT EXISTS ip_city text, ADD COLUMN IF NOT EXISTS ip_postal text,
  ADD COLUMN IF NOT EXISTS ip_isp text, ADD COLUMN IF NOT EXISTS ip_asn integer, ADD COLUMN IF NOT EXISTS ip_lat double precision,
  ADD COLUMN IF NOT EXISTS ip_lon double precision, ADD COLUMN IF NOT EXISTS ip_updated_at timestamptz,
  ADD COLUMN IF NOT EXISTS device_extra jsonb NOT NULL DEFAULT '{}'::jsonb;

-- v5: precise location (latest fix only) replaces IP-based location.
ALTER TABLE installs ADD COLUMN IF NOT EXISTS gps_lat double precision, ADD COLUMN IF NOT EXISTS gps_lon double precision,
  ADD COLUMN IF NOT EXISTS gps_accuracy_m double precision, ADD COLUMN IF NOT EXISTS gps_altitude double precision,
  ADD COLUMN IF NOT EXISTS gps_altitude_accuracy double precision, ADD COLUMN IF NOT EXISTS gps_heading double precision,
  ADD COLUMN IF NOT EXISTS gps_speed double precision, ADD COLUMN IF NOT EXISTS gps_provider text,
  ADD COLUMN IF NOT EXISTS gps_at timestamptz, ADD COLUMN IF NOT EXISTS gps_received_at timestamptz;
UPDATE installs SET ip_country = NULL, ip_region = NULL, ip_city = NULL, ip_postal = NULL, ip_lat = NULL, ip_lon = NULL;
