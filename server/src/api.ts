// REST API v1 used by the web UI and future clients (same token as MCP).

import * as path from "node:path";
import { issueSession, clearSession, LoginThrottle } from "./auth.js";
import type { Brain, VaultSettings } from "./brain.js";
import { DEFAULT_SETTINGS } from "./brain.js";
import type { Config } from "./config.js";
import { cleanName, parseScope, type DeviceStore } from "./devices.js";
import { IdempotencyCache } from "./idempotency.js";
import type { GitSync } from "./git.js";
import { Router, sendFile, type Ctx } from "./http.js";
import { safeVaultPath } from "./paths.js";
import { fuzzyScore } from "./search.js";
import { HttpError } from "./vault.js";

function str(v: unknown, name: string, required = true): string {
  if (typeof v === "string") return v;
  if (!required && (v === undefined || v === null)) return "";
  throw new HttpError(400, `"${name}" must be a string`, "invalid");
}

export const SERVER_VERSION = "0.2.0";

export function buildApi(deps: { brain: Brain; cfg: Config; git: GitSync; throttle: LoginThrottle; devices: DeviceStore; dataDir: string }) {
  const { brain, cfg, git, throttle, devices } = deps;
  const r = new Router();
  const idem = new IdempotencyCache(deps.dataDir);

  // Keep pinned notes pointing at the right files when notes move or go away.
  brain.on("renamed", (from: string, to: string) => {
    const i = cfg.data.pinned.indexOf(from);
    if (i !== -1) {
      cfg.data.pinned[i] = to;
      cfg.save();
    }
  });
  brain.on("deleted", (p: string) => {
    if (cfg.data.pinned.includes(p)) {
      cfg.data.pinned = cfg.data.pinned.filter((x) => x !== p);
      cfg.save();
    }
  });

  // ----- health (public, so a phone can check it reached the right server before pairing) -----
  r.get("/api/v1/health", () => ({ ok: true, service: "obsidian-web-brain", version: SERVER_VERSION, setupComplete: cfg.setupComplete }));
  const src = (ctx: Ctx) => (ctx.req.headers.authorization ? "api" : "ui") as "api" | "ui";

  // ----- setup & auth (unauthenticated routes are whitelisted in main.ts) -----
  r.get("/api/v1/setup/status", () => ({ setupComplete: cfg.setupComplete }));
  r.post("/api/v1/setup", async (ctx) => {
    if (cfg.setupComplete) throw new HttpError(409, "Setup is already complete", "done");
    const b = await ctx.json<{ code?: string; password?: string }>();
    if (!cfg.setupCode || str(b.code, "code").trim() !== cfg.setupCode) throw new HttpError(403, "Wrong setup code. Find it in the service log or in setup-code.txt in the data directory.", "bad_code");
    await cfg.setPassword(str(b.password, "password"));
    // New installs get a per-device key for their first MCP client instead of a shared token.
    const { key, device } = devices.create("First MCP client", "full");
    cfg.retireToken();
    cfg.finishSetup();
    issueSession(cfg, ctx.res);
    return { ok: true, mcpToken: key, device };
  });
  r.post("/api/v1/auth/login", async (ctx) => {
    const wait = throttle.check();
    if (wait > 0) throw new HttpError(429, `Too many failed attempts. Try again in ${Math.ceil(wait / 1000)} s.`, "throttled");
    const b = await ctx.json<{ password?: string }>();
    const ok = await cfg.verifyPassword(str(b.password, "password"));
    if (!ok) {
      throttle.fail();
      throw new HttpError(401, "Wrong password", "bad_password");
    }
    throttle.success();
    issueSession(cfg, ctx.res);
    return { ok: true };
  });
  r.post("/api/v1/auth/logout", (ctx) => {
    clearSession(ctx.res);
    return { ok: true };
  });
  r.get("/api/v1/auth/me", (ctx) => {
    const w = ctx.who!;
    return { ok: true, kind: w.kind, scope: w.scope, device: w.kind === "device" ? { id: w.deviceId, name: w.deviceName } : null };
  });
  // The shared (legacy) token. Kept working until the user retires it.
  r.get("/api/v1/auth/token", () => ({ token: cfg.data.mcpToken, retired: cfg.data.legacyTokenRetired, lastUsedAt: cfg.legacyTokenLastUsed }), "session");
  r.post("/api/v1/auth/token/rotate", () => ({ token: cfg.rotateToken() }), "session");
  r.post("/api/v1/auth/token/retire", () => {
    cfg.retireToken();
    return { ok: true };
  }, "session");
  r.post("/api/v1/auth/password", async (ctx) => {
    const b = await ctx.json<{ current?: string; next?: string }>();
    if (!(await cfg.verifyPassword(str(b.current, "current")))) throw new HttpError(401, "Current password is wrong", "bad_password");
    await cfg.setPassword(str(b.next, "next"));
    issueSession(cfg, ctx.res);
    return { ok: true };
  }, "session");

  // ----- devices and access -----
  r.get("/api/v1/devices", () => ({
    devices: devices.list(),
    sharedToken: { active: !!cfg.data.mcpToken, lastUsedAt: cfg.legacyTokenLastUsed },
    pendingPairings: devices.pendingPairings(),
  }), "full");
  r.post("/api/v1/devices", async (ctx) => {
    const b = await ctx.json<{ name?: string; scope?: string }>();
    return devices.create(cleanName(b.name), parseScope(b.scope ?? "write"));
  }, "full");
  r.put("/api/v1/devices/:id", async (ctx) => {
    const b = await ctx.json<{ name?: string; scope?: string }>();
    return devices.update(ctx.params.id, b);
  }, "full");
  r.delete("/api/v1/devices/:id", (ctx) => {
    devices.revoke(ctx.params.id);
    return { ok: true };
  }, "full");
  r.post("/api/v1/devices/pair/start", async (ctx) => {
    const b = await ctx.json<{ name?: string; scope?: string }>();
    return devices.startPairing(cleanName(b.name, "Phone"), parseScope(b.scope ?? "write"));
  }, "full");
  r.post("/api/v1/devices/pair/cancel", async (ctx) => {
    const b = await ctx.json<{ code?: string }>();
    devices.cancelPairing(str(b.code, "code"));
    return { ok: true };
  }, "full");
  // Public: the phone has no key yet. Codes are single use, expire in 10 minutes,
  // and five wrong tries cancel every open code.
  r.post("/api/v1/devices/pair/finish", async (ctx) => {
    if (!cfg.setupComplete) throw new HttpError(503, "Setup required", "setup_required");
    const b = await ctx.json<{ code?: string; name?: string }>();
    return devices.finishPairing(b.code, b.name);
  });

  // ----- vault reads -----
  r.get("/api/v1/tree", () => brain.tree());
  r.get("/api/v1/note", async (ctx) => brain.read(str(ctx.query("path"), "path")));
  r.get("/api/v1/meta", (ctx) => brain.meta(str(ctx.query("path"), "path")));
  r.get("/api/v1/backlinks", (ctx) => brain.backlinks(str(ctx.query("path"), "path")));
  r.get("/api/v1/outgoing", (ctx) => brain.outgoing(str(ctx.query("path"), "path")));
  r.get("/api/v1/resolve", (ctx) => ({ path: brain.resolveLink(str(ctx.query("link"), "link"), ctx.query("source") ?? "") }));
  r.get("/api/v1/search", (ctx) => {
    const q = ctx.query("q") ?? "";
    const sort = ctx.query("sort") === "path" ? "path" : "relevance";
    return { query: q, results: brain.search(q, { limit: Number(ctx.query("limit") ?? 200), sort }) };
  });
  r.get("/api/v1/switcher", (ctx) => {
    const q = ctx.query("q") ?? "";
    const out: { path: string; alias?: string; score: number; ranges: [number, number][] }[] = [];
    for (const f of brain.index.files.values()) {
      const label = f.md ? f.path.replace(/\.md$/i, "") : f.path;
      const s = fuzzyScore(q, label);
      if (s) out.push({ path: f.path, score: s.score, ranges: s.ranges });
      for (const a of brain.index.aliases(f.path)) {
        const sa = fuzzyScore(q, a);
        if (sa) out.push({ path: f.path, alias: a, score: sa.score - 0.001, ranges: sa.ranges });
      }
    }
    out.sort((a, b) => b.score - a.score || a.path.localeCompare(b.path));
    return out.slice(0, Number(ctx.query("limit") ?? 50));
  });
  r.get("/api/v1/recent", (ctx) => {
    const n = Number(ctx.query("limit") ?? 20);
    return [...brain.index.files.values()].filter((f) => f.md).sort((a, b) => b.mtime - a.mtime).slice(0, n).map((f) => ({ path: f.path, mtime: f.mtime }));
  });
  r.get("/api/v1/tags", () => brain.index.tagCounts());
  r.get("/api/v1/tags/notes", (ctx) => brain.index.notesWithTag(str(ctx.query("tag"), "tag")));
  r.get("/api/v1/properties", () => brain.index.properties());
  r.get("/api/v1/properties/values", (ctx) => brain.index.propertyValues(str(ctx.query("key"), "key")));
  r.get("/api/v1/unresolved", () => brain.index.unresolvedLinks());
  r.get("/api/v1/orphans", (ctx) => brain.index.orphans(ctx.query("all") === "1"));
  r.get("/api/v1/deadends", (ctx) => brain.index.deadends(ctx.query("all") === "1"));
  r.get("/api/v1/graph", (ctx) =>
    brain.index.graph({
      showTags: ctx.query("showTags") === "1",
      showAttachments: ctx.query("showAttachments") === "1",
      hideUnresolved: ctx.query("hideUnresolved") === "1",
      showOrphans: ctx.query("showOrphans") !== "0",
    }),
  );
  r.get("/api/v1/file", (ctx) => {
    const p = brain.resolvePathArg(str(ctx.query("path"), "path"), ctx.query("source") ?? "");
    if (!brain.index.files.has(p)) throw new HttpError(404, "Not found", "not_found");
    return sendFile(ctx.req, ctx.res, brain.vault.abs(p), { cache: "private, no-cache", untrusted: true });
  });

  // ----- vault writes -----
  r.put("/api/v1/note", async (ctx) => {
    const b = await ctx.json<{ path?: string; content?: string; etag?: string }>();
    return brain.write(str(b.path, "path"), str(b.content, "content"), { ifMatch: b.etag ?? null, source: src(ctx) });
  });
  r.post("/api/v1/note", async (ctx) => {
    const b = await ctx.json<{ path?: string; content?: string; template?: string }>();
    let content = str(b.content, "content", false);
    const p = b.path ? str(b.path, "path") : undefined;
    if (b.template) content = await brain.renderTemplate(str(b.template, "template"), p ? path.basename(p).replace(/\.md$/i, "") : "Untitled");
    return brain.create(p, content, src(ctx));
  });
  r.post("/api/v1/note/append", async (ctx) => {
    const b = await ctx.json<{ path?: string; text?: string }>();
    return brain.append(str(b.path, "path"), str(b.text, "text"), src(ctx));
  });
  r.post("/api/v1/note/prepend", async (ctx) => {
    const b = await ctx.json<{ path?: string; text?: string }>();
    return brain.prepend(str(b.path, "path"), str(b.text, "text"), src(ctx));
  });
  r.post("/api/v1/rename", async (ctx) => {
    const b = await ctx.json<{ from?: string; to?: string }>();
    return brain.rename(str(b.from, "from"), str(b.to, "to"), src(ctx));
  });
  r.delete("/api/v1/note", (ctx) => brain.delete(str(ctx.query("path"), "path"), src(ctx)));
  r.post("/api/v1/folder", async (ctx) => {
    const b = await ctx.json<{ path?: string }>();
    await brain.mkdir(str(b.path, "path"), src(ctx));
    return { ok: true };
  });
  r.post("/api/v1/attachment", async (ctx) => {
    const name = str(ctx.query("name"), "name");
    const data = await ctx.raw();
    return brain.uploadAttachment(name, data, src(ctx), ctx.query("note") ?? undefined);
  });
  r.post("/api/v1/property", async (ctx) => {
    const b = await ctx.json<{ path?: string; key?: string; value?: unknown }>();
    return brain.setProperty(str(b.path, "path"), str(b.key, "key"), b.value, src(ctx));
  });
  r.delete("/api/v1/property", (ctx) => brain.removeProperty(str(ctx.query("path"), "path"), str(ctx.query("key"), "key"), src(ctx)));

  // ----- quick capture (phone share sheet, widget, offline outbox) -----
  // Idempotency-Key makes retries from the phone's outbox safe: the same key
  // returns the first result instead of appending twice.
  r.post("/api/v1/capture", async (ctx) => {
    const b = await ctx.json<{ text?: string; to?: string; path?: string; title?: string }>();
    const text = str(b.text, "text");
    if (!text.trim()) throw new HttpError(400, "Nothing to capture", "invalid");
    const who = ctx.who!;
    const owner = who.kind === "device" ? who.deviceId : who.kind;
    const keyHeader = ctx.req.headers["idempotency-key"];
    const key = typeof keyHeader === "string" && keyHeader.trim() ? `${owner}:${keyHeader.trim().slice(0, 128)}` : null;
    if (key) {
      const prev = idem.get(key);
      if (prev) return { ...prev, replayed: true };
    }
    const to = b.to ?? "daily";
    let out: { path: string; etag: string };
    if (to === "daily") {
      const { path: daily } = await brain.daily(new Date(), src(ctx));
      out = await brain.append(daily, text, src(ctx));
    } else if (to === "note") {
      out = await brain.append(str(b.path, "path"), text, src(ctx));
    } else if (to === "new") {
      const title = (str(b.title, "title", false).trim() || text.trim().split("\n")[0]).replace(/[\\/:*?"<>|#^[\]]/g, " ").trim().slice(0, 80) || "Capture";
      const rel = brain.availablePath(cfg.data.settings.newNoteFolder, title, "md");
      const c = await brain.create(rel, text.endsWith("\n") ? text : text + "\n", src(ctx));
      out = { path: c.path, etag: c.etag };
    } else throw new HttpError(400, '"to" must be daily, note or new', "invalid");
    const result = { ok: true, path: out.path, etag: out.etag };
    if (key) idem.set(key, result);
    return result;
  });

  // ----- pinned notes -----
  r.get("/api/v1/pins", () => ({ paths: cfg.data.pinned.filter((p) => brain.index.files.has(p)) }));
  r.put("/api/v1/pins", async (ctx) => {
    const b = await ctx.json<{ paths?: unknown }>();
    if (!Array.isArray(b.paths) || b.paths.some((p) => typeof p !== "string")) throw new HttpError(400, '"paths" must be a list of note paths', "invalid");
    const seen = new Set<string>();
    const next: string[] = [];
    for (const p of b.paths as string[]) {
      const rel = brain.resolvePathArg(p);
      if (!brain.index.files.has(rel)) throw new HttpError(404, `Note not found: ${p}`, "not_found");
      if (!seen.has(rel)) next.push(rel), seen.add(rel);
    }
    cfg.data.pinned = next.slice(0, 50);
    cfg.save();
    return { paths: cfg.data.pinned };
  });

  // ----- templates & daily -----
  r.get("/api/v1/templates", () => brain.templates());
  r.get("/api/v1/template/render", (ctx) => brain.renderTemplate(str(ctx.query("path"), "path"), ctx.query("title") ?? "").then((text) => ({ text })));
  r.post("/api/v1/daily", async (ctx) => {
    const b = await ctx.json<{ date?: string }>();
    const d = b.date ? new Date(b.date + "T12:00:00") : new Date();
    if (isNaN(d.getTime())) throw new HttpError(400, "Invalid date", "invalid");
    return brain.daily(d, src(ctx));
  });
  r.get("/api/v1/daily/adjacent", (ctx) => ({ path: brain.adjacentDaily(str(ctx.query("path"), "path"), ctx.query("dir") === "prev" ? -1 : 1) }));

  // ----- trash -----
  r.get("/api/v1/trash", () => brain.vault.listTrash());
  r.post("/api/v1/trash/restore", async (ctx) => {
    const b = await ctx.json<{ path?: string }>();
    return brain.restore(str(b.path, "path"), src(ctx));
  });

  // ----- settings -----
  r.get("/api/v1/settings", () => cfg.data.settings);
  r.put("/api/v1/settings", async (ctx) => {
    const b = await ctx.json<Partial<VaultSettings>>();
    const next = { ...cfg.data.settings };
    for (const k of Object.keys(DEFAULT_SETTINGS) as (keyof VaultSettings)[]) {
      if (b[k] === undefined) continue;
      const v = str(b[k], k);
      next[k] = k === "dailyFormat" ? v.trim() || "YYYY-MM-DD" : v.trim() ? safeVaultPath(v.trim()) || "" : "";
      if (k === "attachmentFolder" && v.trim().startsWith("./")) next[k] = v.trim();
    }
    cfg.data.settings = next;
    cfg.save();
    return next;
  }, "full");

  // ----- git -----
  // Git setup and sync are admin actions: only the browser session or a "full" key.
  const admin = {
    get: (p: string, h: Parameters<Router["get"]>[1]) => r.get(p, h, "full"),
    post: (p: string, h: Parameters<Router["post"]>[1]) => r.post(p, h, "full"),
  };
  r.get("/api/v1/git/status", () => git.status());
  admin.get("/api/v1/git/log", () => git.log());
  admin.post("/api/v1/git/key", async (ctx) => {
    const b = await ctx.json<{ regenerate?: boolean }>();
    return { publicKey: await git.ensureKey(!!b.regenerate) };
  });
  admin.post("/api/v1/git/hostkey", async (ctx) => {
    const b = await ctx.json<{ remote?: string }>();
    const s = await git.scanHostKey(str(b.remote, "remote"));
    return { host: s.host, fingerprint: s.fingerprint, pinned: s.pinned, matchesPinned: s.matchesPinned };
  });
  admin.post("/api/v1/git/connect", async (ctx) => {
    const b = await ctx.json<{ remote?: string; branch?: string; authorName?: string; authorEmail?: string; fingerprint?: string }>();
    return git.connect({
      remote: str(b.remote, "remote"),
      branch: str(b.branch, "branch", false) || "main",
      authorName: str(b.authorName, "authorName", false),
      authorEmail: str(b.authorEmail, "authorEmail", false),
      acceptFingerprint: str(b.fingerprint, "fingerprint"),
    });
  });
  admin.post("/api/v1/git/disconnect", () => {
    git.disconnect();
    return git.status();
  });
  admin.post("/api/v1/git/commit", async (ctx) => {
    const b = await ctx.json<{ message?: string }>();
    const committed = await git.commitPending(b.message ? str(b.message, "message") : "Manual commit");
    return { committed, status: git.status() };
  });
  admin.post("/api/v1/git/sync", () => git.sync("manual"));
  admin.post("/api/v1/git/pull", () => git.sync("pull"));
  admin.get("/api/v1/git/conflicts", () => git.conflicts);
  admin.post("/api/v1/git/resolve", async (ctx) => {
    const b = await ctx.json<{ resolutions?: Record<string, { choice: "ours" | "theirs" | "manual"; content?: string }> }>();
    if (!b.resolutions || typeof b.resolutions !== "object") throw new HttpError(400, "resolutions required", "invalid");
    return git.resolve(b.resolutions);
  });

  return r;
}
