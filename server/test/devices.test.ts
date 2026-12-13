import * as fs from "node:fs";
import * as os from "node:os";
import * as path from "node:path";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createApp, type App } from "../src/app.js";
import { makeBrain } from "./helpers.js";

const tmp = (p: string) => fs.mkdtempSync(path.join(os.tmpdir(), p));

/** Boot an install that already went through setup the old way (shared token). */
async function bootLegacy() {
  const dataDir = tmp("brain-dev-data-");
  const app: App = await createApp({ dataDir, vaultDir: path.join(dataDir, "vault"), host: "127.0.0.1", port: 0, webDir: tmp("brain-web-"), dev: true });
  await app.cfg.setPassword("longpassword");
  const legacy = app.cfg.rotateToken();
  const port = await app.listen();
  const base = `http://127.0.0.1:${port}`;
  let cookie = "";
  const call = async (method: string, p: string, body?: unknown, headers: Record<string, string> = {}) => {
    const r = await fetch(base + p, {
      method,
      headers: { "Content-Type": "application/json", ...headers },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const sc = r.headers.get("set-cookie");
    if (sc) cookie = sc.split(";")[0];
    const text = await r.text();
    let json: any = null;
    try {
      json = JSON.parse(text);
    } catch {
      json = text;
    }
    return { status: r.status, json, headers: r.headers };
  };
  const ui = (method: string, p: string, body?: unknown) => call(method, p, body, { Cookie: cookie, "X-Brain-Request": "1" });
  const as = (key: string) => (method: string, p: string, body?: unknown, extra: Record<string, string> = {}) => call(method, p, body, { Authorization: `Bearer ${key}`, ...extra });
  await call("POST", "/api/v1/auth/login", { password: "longpassword" });
  const mcp = async (key: string, method: string, params: unknown = {}) => {
    const r = await call("POST", "/mcp", { jsonrpc: "2.0", id: 1, method, params }, { Authorization: `Bearer ${key}`, Accept: "application/json, text/event-stream" });
    return r.json.result;
  };
  return { app, base, legacy, ui, as, call, mcp, dataDir };
}

describe("device keys, scopes and pairing", () => {
  let s: Awaited<ReturnType<typeof bootLegacy>>;
  beforeAll(async () => {
    s = await bootLegacy();
  });
  afterAll(async () => {
    await s.app.close();
  });

  it("health is public and says nothing private", async () => {
    const r = await s.call("GET", "/api/v1/health");
    expect(r.status).toBe(200);
    expect(r.json).toEqual({ ok: true, service: "obsidian-web-brain", version: expect.any(String), setupComplete: true });
  });

  it("keeps the old shared token working, with a warning header", async () => {
    const r = await s.as(s.legacy)("GET", "/api/v1/tree");
    expect(r.status).toBe(200);
    expect(r.headers.get("x-brain-warning")).toMatch(/shared-token/);
    const me = await s.as(s.legacy)("GET", "/api/v1/auth/me");
    expect(me.json).toMatchObject({ kind: "legacy", scope: "full" });
  });

  it("a read-only key can read but not write, over REST and MCP", async () => {
    const made = await s.ui("POST", "/api/v1/devices", { name: "Tablet", scope: "read" });
    expect(made.status).toBe(200);
    expect(made.json.key).toMatch(/^brk_/);
    expect(made.json.device).not.toHaveProperty("keyHash");
    const key = made.json.key as string;
    const ro = s.as(key);
    expect((await ro("GET", "/api/v1/tree")).status).toBe(200);
    const w = await ro("POST", "/api/v1/note", { path: "Nope.md", content: "x" });
    expect(w.status).toBe(403);
    expect(w.json.code).toBe("scope");
    const list = await s.mcp(key, "tools/list");
    const names = list.tools.map((t: { name: string }) => t.name);
    expect(names).toContain("search_notes");
    expect(names).not.toContain("create_note");
    const call = await s.mcp(key, "tools/call", { name: "create_note", arguments: { path: "Nope.md", content: "x" } });
    expect(call.isError).toBe(true);
    expect(fs.existsSync(path.join(s.dataDir, "vault", "Nope.md"))).toBe(false);
    // the stored file never holds the key itself
    expect(fs.readFileSync(path.join(s.dataDir, "devices.json"), "utf8")).not.toContain(key);
  });

  it("a write key can edit notes but not manage devices, git or the shared token", async () => {
    const { key } = (await s.ui("POST", "/api/v1/devices", { name: "Laptop", scope: "write" })).json;
    const rw = s.as(key);
    expect((await rw("POST", "/api/v1/note", { path: "Written.md", content: "hi" })).status).toBe(200);
    expect((await rw("GET", "/api/v1/devices")).status).toBe(403);
    expect((await rw("POST", "/api/v1/git/sync")).status).toBe(403);
    expect((await rw("GET", "/api/v1/auth/token")).status).toBe(403);
    expect((await rw("PUT", "/api/v1/settings", { dailyFolder: "x" })).status).toBe(403);
    // live updates accept device keys
    const ac = new AbortController();
    const ev = await fetch(s.base + "/api/v1/events", { headers: { Authorization: `Bearer ${key}` }, signal: ac.signal });
    expect(ev.status).toBe(200);
    expect(ev.headers.get("content-type")).toMatch(/event-stream/);
    ac.abort();
  });

  it("pairs a phone with a one-time code", async () => {
    const start = await s.ui("POST", "/api/v1/devices/pair/start", { name: "Phone", scope: "write" });
    expect(start.status).toBe(200);
    expect(start.json.code).toMatch(/^\d{6}$/);
    const fin = await s.call("POST", "/api/v1/devices/pair/finish", { code: start.json.code, name: "Pixel" });
    expect(fin.status).toBe(200);
    expect(fin.json.device).toMatchObject({ name: "Pixel", scope: "write" });
    const me = await s.as(fin.json.key)("GET", "/api/v1/auth/me");
    expect(me.json).toMatchObject({ kind: "device", scope: "write", device: { name: "Pixel" } });
    // single use
    expect((await s.call("POST", "/api/v1/devices/pair/finish", { code: start.json.code })).status).toBe(403);
  });

  it("five wrong codes cancel every open code", async () => {
    const start = await s.ui("POST", "/api/v1/devices/pair/start", { scope: "read" });
    const good = start.json.code as string;
    const wrong = good === "000000" ? "111111" : "000000";
    const results: number[] = [];
    for (let i = 0; i < 5; i++) results.push((await s.call("POST", "/api/v1/devices/pair/finish", { code: wrong })).status);
    expect(results.slice(0, 4).every((x) => x === 403)).toBe(true);
    expect(results[4]).toBe(429);
    expect((await s.call("POST", "/api/v1/devices/pair/finish", { code: good })).status).toBe(403);
  });

  it("revoking a device stops its key at once", async () => {
    const { key, device } = (await s.ui("POST", "/api/v1/devices", { name: "Old phone", scope: "read" })).json;
    expect((await s.as(key)("GET", "/api/v1/tree")).status).toBe(200);
    expect((await s.ui("DELETE", `/api/v1/devices/${device.id}`)).status).toBe(200);
    expect((await s.as(key)("GET", "/api/v1/tree")).status).toBe(401);
  });

  it("capture appends once per Idempotency-Key", async () => {
    const { key } = (await s.ui("POST", "/api/v1/devices", { name: "Capture phone", scope: "write" })).json;
    const send = () => s.as(key)("POST", "/api/v1/capture", { text: "- buy filters", to: "note", path: "Inbox" }, { "Idempotency-Key": "abc-1" });
    const a = await send();
    const b = await send();
    expect(a.status).toBe(200);
    expect(b.json.replayed).toBe(true);
    const text = fs.readFileSync(path.join(s.dataDir, "vault", "Inbox.md"), "utf8");
    expect(text.match(/buy filters/g)?.length).toBe(1);
    const daily = await s.as(key)("POST", "/api/v1/capture", { text: "- daily thought" });
    expect(daily.json.path).toMatch(/\d{4}-\d{2}-\d{2}\.md$/);
    const fresh = await s.as(key)("POST", "/api/v1/capture", { text: "A whole new idea\nwith detail", to: "new" });
    expect(fresh.json.path).toBe("A whole new idea.md");
  });

  it("pins follow renames and drop deleted notes", async () => {
    await s.ui("POST", "/api/v1/note", { path: "Pin me.md", content: "x" });
    await s.ui("POST", "/api/v1/note", { path: "Pin too.md", content: "y" });
    expect((await s.ui("PUT", "/api/v1/pins", { paths: ["Pin me", "Pin too.md"] })).json.paths).toEqual(["Pin me.md", "Pin too.md"]);
    await s.ui("POST", "/api/v1/rename", { from: "Pin me.md", to: "Moved/Pinned.md" });
    await s.ui("DELETE", "/api/v1/note?path=" + encodeURIComponent("Pin too.md"));
    expect((await s.ui("GET", "/api/v1/pins")).json.paths).toEqual(["Moved/Pinned.md"]);
  });

  it("retiring the shared token turns it off but keeps the install set up", async () => {
    expect((await s.ui("POST", "/api/v1/auth/token/retire")).status).toBe(200);
    expect((await s.as(s.legacy)("GET", "/api/v1/tree")).status).toBe(401);
    expect((await s.call("GET", "/api/v1/setup/status")).json.setupComplete).toBe(true);
    const listed = await s.ui("GET", "/api/v1/devices");
    expect(listed.json.sharedToken.active).toBe(false);
  });
});

describe("vault safety fixes", () => {
  it("edit_note style reads can't reach hidden files", async () => {
    const { brain, dir } = await makeBrain({ "A.md": "a" });
    fs.mkdirSync(path.join(dir, ".git"));
    fs.writeFileSync(path.join(dir, ".git", "config"), "[remote]\nurl = secret");
    await expect(brain.replaceText(".git/config", "secret", "x", { source: "mcp" })).rejects.toMatchObject({ status: 404 });
    await expect(brain.replaceLines(".git/config", 1, 1, "x", { source: "mcp" })).rejects.toMatchObject({ status: 404 });
    expect(fs.readFileSync(path.join(dir, ".git", "config"), "utf8")).toContain("secret");
  });

  it("a symlinked folder can't be used to write outside the vault", async () => {
    const { brain, dir } = await makeBrain({ "A.md": "a" });
    const outside = tmp("brain-outside-");
    fs.symlinkSync(outside, path.join(dir, "Link"));
    await expect(brain.create("Link/Escape.md", "x", "mcp")).rejects.toMatchObject({ status: 400 });
    expect(fs.existsSync(path.join(outside, "Escape.md"))).toBe(false);
  });
});

describe("relevance-ranked search", () => {
  it("puts the note named after the query first", async () => {
    const { brain } = await makeBrain({
      "Archive/a note.md": "homelab homelab homelab mentioned a lot",
      "B.md": "the homelab rack",
      "Homelab.md": "# Rack\nnetwork",
      "Zeta.md": "---\naliases: [homelab setup]\n---\nother",
    });
    const res = brain.search("homelab");
    expect(res[0].path).toBe("Homelab.md");
    expect(res[1].path).toBe("Zeta.md");
    expect(brain.search("homelab", { sort: "path" }).map((r) => r.path)).toEqual(["Archive/a note.md", "B.md", "Homelab.md", "Zeta.md"]);
  });

  it("limit keeps the best matches, not the first alphabetically", async () => {
    const files: Record<string, string> = {};
    for (let i = 0; i < 30; i++) files[`A${String(i).padStart(2, "0")}.md`] = "mentions rocket once";
    files["Rocket.md"] = "rocket";
    const { brain } = await makeBrain(files);
    expect(brain.search("rocket", { limit: 5 })[0].path).toBe("Rocket.md");
  });
});
