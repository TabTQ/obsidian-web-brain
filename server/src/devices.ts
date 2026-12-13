// Per-device API keys with scopes, plus short-lived pairing codes.
// Keys are shown once and stored only as SHA-256 hashes (devices.json, mode 0600).

import { createHash, randomBytes, randomInt, timingSafeEqual } from "node:crypto";
import * as fs from "node:fs";
import * as path from "node:path";
import { HttpError } from "./vault.js";

export type Scope = "read" | "write" | "full";
export const SCOPES: Scope[] = ["read", "write", "full"];
const RANK: Record<Scope, number> = { read: 1, write: 2, full: 3 };

/** True if a principal holding `have` may do something that needs `need`. */
export function scopeAllows(have: Scope, need: Scope): boolean {
  return RANK[have] >= RANK[need];
}

export function parseScope(v: unknown): Scope {
  if (typeof v === "string" && (SCOPES as string[]).includes(v)) return v as Scope;
  throw new HttpError(400, `"scope" must be one of ${SCOPES.join(", ")}`, "invalid");
}

export interface Device {
  id: string;
  name: string;
  scope: Scope;
  /** SHA-256 hex of the key. */
  keyHash: string;
  /** First characters of the key, safe to show so the user can tell keys apart. */
  hint: string;
  createdAt: number;
  lastUsedAt: number | null;
}

export type PublicDevice = Omit<Device, "keyHash">;

interface Pairing {
  code: string;
  name: string;
  scope: Scope;
  expiresAt: number;
}

const PAIR_TTL_MS = 10 * 60_000;
const MAX_PAIR_FAILURES = 5;
const NAME_MAX = 60;

function hashKey(key: string): string {
  return createHash("sha256").update(key).digest("hex");
}

export function cleanName(v: unknown, fallback = "New device"): string {
  const s = typeof v === "string" ? v.replace(/[\u0000-\u001f]/g, "").trim() : "";
  return (s || fallback).slice(0, NAME_MAX);
}

export class DeviceStore {
  readonly file: string;
  private devices: Device[] = [];
  private pairings = new Map<string, Pairing>();
  private pairFailures = 0;
  private lastSaveOfUse = 0;

  constructor(dataDir: string) {
    this.file = path.join(dataDir, "devices.json");
    if (fs.existsSync(this.file)) {
      const raw = JSON.parse(fs.readFileSync(this.file, "utf8"));
      this.devices = Array.isArray(raw.devices) ? raw.devices.filter((d: Device) => d && d.id && d.keyHash && SCOPES.includes(d.scope)) : [];
    }
  }

  private save() {
    const tmp = this.file + ".tmp";
    fs.writeFileSync(tmp, JSON.stringify({ version: 1, devices: this.devices }, null, 2), { mode: 0o600 });
    fs.renameSync(tmp, this.file);
  }

  list(): PublicDevice[] {
    return this.devices.map(({ keyHash: _k, ...d }) => d).sort((a, b) => b.createdAt - a.createdAt);
  }

  /** Create a device and return its key (the only time the key is visible). */
  create(name: string, scope: Scope): { key: string; device: PublicDevice } {
    const key = "brk_" + randomBytes(32).toString("base64url");
    const d: Device = {
      id: randomBytes(8).toString("hex"),
      name: cleanName(name),
      scope,
      keyHash: hashKey(key),
      hint: key.slice(0, 10),
      createdAt: Date.now(),
      lastUsedAt: null,
    };
    this.devices.push(d);
    this.save();
    const { keyHash: _k, ...pub } = d;
    return { key, device: pub };
  }

  update(id: string, patch: { name?: unknown; scope?: unknown }): PublicDevice {
    const d = this.devices.find((x) => x.id === id);
    if (!d) throw new HttpError(404, "No such device", "not_found");
    if (patch.name !== undefined) d.name = cleanName(patch.name, d.name);
    if (patch.scope !== undefined) d.scope = parseScope(patch.scope);
    this.save();
    const { keyHash: _k, ...pub } = d;
    return pub;
  }

  revoke(id: string): void {
    const before = this.devices.length;
    this.devices = this.devices.filter((d) => d.id !== id);
    if (this.devices.length === before) throw new HttpError(404, "No such device", "not_found");
    this.save();
  }

  /** Look up a presented key. Constant-time compare on the hash. */
  check(key: string): Device | null {
    if (!key.startsWith("brk_")) return null;
    const h = Buffer.from(hashKey(key), "hex");
    let found: Device | null = null;
    for (const d of this.devices) {
      const want = Buffer.from(d.keyHash, "hex");
      if (want.length === h.length && timingSafeEqual(want, h)) found = d;
    }
    if (found) {
      const now = Date.now();
      found.lastUsedAt = now;
      // Persist "last used" at most once a minute so reads stay cheap.
      if (now - this.lastSaveOfUse > 60_000) {
        this.lastSaveOfUse = now;
        try {
          this.save();
        } catch {
          /* best effort */
        }
      }
    }
    return found;
  }

  // ----- pairing -----

  startPairing(name: string, scope: Scope): { code: string; expiresAt: number } {
    this.prunePairings();
    let code: string;
    do code = String(randomInt(0, 1_000_000)).padStart(6, "0");
    while (this.pairings.has(code));
    const p: Pairing = { code, name: cleanName(name, "Phone"), scope, expiresAt: Date.now() + PAIR_TTL_MS };
    this.pairings.set(code, p);
    this.pairFailures = 0;
    return { code, expiresAt: p.expiresAt };
  }

  cancelPairing(code: string) {
    this.pairings.delete(code);
  }

  /** Redeem a code once. Five wrong codes cancel every open code. */
  finishPairing(code: unknown, deviceName: unknown): { key: string; device: PublicDevice } {
    this.prunePairings();
    const c = typeof code === "string" ? code.replace(/\D/g, "") : "";
    const p = c.length === 6 ? this.pairings.get(c) : undefined;
    if (!p) {
      this.pairFailures++;
      if (this.pairFailures >= MAX_PAIR_FAILURES) {
        this.pairings.clear();
        this.pairFailures = 0;
        throw new HttpError(429, "Too many wrong codes. Start pairing again from the web app.", "pair_locked");
      }
      throw new HttpError(403, "That pairing code is wrong or has expired.", "bad_code");
    }
    this.pairings.delete(c);
    this.pairFailures = 0;
    return this.create(cleanName(deviceName, p.name), p.scope);
  }

  pendingPairings(): number {
    this.prunePairings();
    return this.pairings.size;
  }

  private prunePairings() {
    const now = Date.now();
    for (const [k, p] of this.pairings) if (p.expiresAt <= now) this.pairings.delete(k);
  }
}
