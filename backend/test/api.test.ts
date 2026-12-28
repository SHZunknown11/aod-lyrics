import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import vm from "node:vm";
import { PGlite } from "@electric-sql/pglite";
import { pgcrypto } from "@electric-sql/pglite/contrib/pgcrypto";

// The real Worker against a real (in-memory) Postgres: only the network client is swapped.
let db: PGlite;
vi.mock("@neondatabase/serverless", () => ({
  neon: () => async (strings: TemplateStringsArray, ...values: any[]) => (await db.sql(strings, ...values)).rows,
}));
const { default: worker } = await import("../src/index");
const { hashPassword } = await import("../src/crypto");

const env: any = { DATABASE_URL: "test", DEVICE_TOKEN_SECRET: "test-secret" };
const read = (p: string) => readFileSync(fileURLToPath(new URL(p, import.meta.url).href), "utf8");

async function call(method: string, path: string, body?: unknown, token?: string) {
  const res = await worker.fetch(new Request("https://test.local" + path, {
    method,
    headers: { "content-type": "application/json", ...(token ? { authorization: "Bearer " + token } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  }), env, {} as any);
  return { status: res.status, body: (await res.json()) as any };
}
const login = (email: string, password: string) => call("POST", "/admin/api/login", { email, password });
const INSTALL = "11111111-2222-3333-4444-555555555555";
let owner = "";

beforeAll(async () => {
  db = new PGlite({ extensions: { pgcrypto } });
  await db.exec(read("../schema.sql"));
}, 60_000);

beforeEach(async () => {
  await db.exec("TRUNCATE installs, deployments, app_releases, admin_sessions, admin_users, settings RESTART IDENTITY CASCADE");
  await db.sql`INSERT INTO admin_users(email, password_hash, role) VALUES ('owner@test.dev', ${await hashPassword("owner-pw", 1000)}, 'owner')`;
  owner = (await login("owner@test.dev", "owner-pw")).body.token;
});

describe("staged rollout", () => {
  const deploy = (version_name: string, rollout_percent: number, status = "published") =>
    call("POST", "/admin/api/deploy", { version_name, rollout_percent, status }, owner);
  async function offered() {
    const { device_token } = (await call("POST", "/v1/register", { install_id: INSTALL })).body;
    return (await call("GET", "/v1/update?code=1", undefined, device_token)).body.update_available;
  }
  beforeEach(async () => {
    await call("POST", "/admin/api/releases", { version_name: "2.0.0", version_code: 20, apk_url: "https://x.test/a.apk" }, owner);
  });

  it("stops offering a release when its rollout is set to 0", async () => {
    await deploy("2.0.0", 100);
    expect(await offered()).toBe(true);
    await deploy("2.0.0", 0);
    expect(await offered()).toBe(false);
  });

  it("stops offering a release that is staged again", async () => {
    await deploy("2.0.0", 100);
    await deploy("2.0.0", 100, "staged");
    expect(await offered()).toBe(false);
  });

  it("lists each release once, with its current rollout", async () => {
    await deploy("2.0.0", 100);
    await deploy("2.0.0", 25);
    const { releases } = (await call("GET", "/admin/api/releases", undefined, owner)).body;
    expect(releases.map((r: any) => [r.version_name, r.rollout_percent])).toEqual([["2.0.0", 25]]);
  });
});

describe("administrators", () => {
  const save = (body: object) => call("POST", "/admin/api/users", { email: "ed@test.dev", role: "editor", ...body }, owner);

  it("changes an existing administrator's password and signs them out", async () => {
    await save({ password: "old-pw" });
    const session = (await login("ed@test.dev", "old-pw")).body.token;
    expect((await save({ password: "new-pw" })).status).toBe(200);
    expect((await login("ed@test.dev", "old-pw")).status).toBe(401);
    expect((await login("ed@test.dev", "new-pw")).status).toBe(200);
    expect((await call("GET", "/admin/api/me", undefined, session)).status).toBe(401);
  });

  it("changes only the role when no password is given", async () => {
    await save({ password: "old-pw" });
    expect((await save({ password: "", role: "viewer" })).status).toBe(200);
    expect((await login("ed@test.dev", "old-pw")).body.role).toBe("viewer");
  });

  it("refuses a new administrator without a password", async () => {
    expect((await save({ password: "" })).status).toBe(400);
    expect((await save({})).status).toBe(400);
  });
});

describe("what a device may send", () => {
  it("registers an install whose extra facts are over the size limit", async () => {
    const r = await call("POST", "/v1/register", { install_id: INSTALL, extra: { brand: "X", big: "y".repeat(5000), soc: "Z" } });
    expect(r.status).toBe(200);
    expect(r.body.device_token).toBeTruthy();
    const row = (await db.sql<any>`SELECT device_extra FROM installs`).rows[0];
    expect(row.device_extra).toEqual({ brand: "X", soc: "Z" });
  });
});

describe("release names", () => {
  it("refuses a version name that isn't a plain version", async () => {
    const r = await call("POST", "/admin/api/releases",
      { version_name: `1'),alert(1),('`, version_code: 30, apk_url: "https://x.test/a.apk" }, owner);
    expect(r.status).toBe(400);
  });
});

// The dashboard's own script, with just enough of a page around it to render.
async function render(tab: string, data: unknown) {
  const main = { innerHTML: "" };
  const page: any = {
    document: { getElementById: () => main, querySelectorAll: () => [] },
    localStorage: { getItem: () => "", setItem() {}, removeItem() {} },
    fetch: async () => ({ status: 200, ok: true, json: async () => data }),
    setTimeout, clearTimeout,
  };
  vm.createContext(page);
  vm.runInContext(read("../public/index.html").match(/<script>([\s\S]*)<\/script>/)![1], page);
  await vm.runInContext(`me = { email: "o", role: "owner" }; tab = ${JSON.stringify(tab)}; loadTab()`, page);
  return main.innerHTML;
}

describe("dashboard", () => {
  it.each([{ sim_country: 1 }, { brand: { toString: 1, valueOf: 1 } }])("shows installs when one sent odd facts: %j", async (device_extra) => {
    const html = await render("installs", { installs: [{ install_id: INSTALL, model: "Pixel", device_extra }] });
    expect(html).toContain("Pixel");
  });

  it("never lets a release name leave its attribute", async () => {
    const version_name = `1'),alert(1),('"><img src=x>`;
    const html = await render("releases", { releases: [{ version_name, version_code: 1, min_sdk: 26, apk_url: "https://x.test" }] });
    expect(html).not.toContain("<img");
    for (const [, js] of html.matchAll(/onclick="([^"]*)"/g)) expect(js).not.toContain("alert");
  });
});
