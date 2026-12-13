// Remembers results of recent requests by Idempotency-Key so a phone that
// retries after a dropped connection doesn't append the same capture twice.

import * as fs from "node:fs";
import * as path from "node:path";

const TTL_MS = 48 * 3600_000;
const MAX = 2000;

export class IdempotencyCache {
  private file: string;
  private map = new Map<string, { at: number; result: Record<string, unknown> }>();

  constructor(dataDir: string) {
    this.file = path.join(dataDir, "idempotency.json");
    try {
      const raw = JSON.parse(fs.readFileSync(this.file, "utf8"));
      for (const [k, v] of Object.entries(raw as Record<string, { at: number; result: Record<string, unknown> }>)) this.map.set(k, v);
    } catch {
      /* first run */
    }
    this.prune();
  }

  get(key: string): Record<string, unknown> | null {
    const e = this.map.get(key);
    if (!e || Date.now() - e.at > TTL_MS) return null;
    return e.result;
  }

  set(key: string, result: Record<string, unknown>) {
    this.map.set(key, { at: Date.now(), result });
    this.prune();
    try {
      const tmp = this.file + ".tmp";
      fs.writeFileSync(tmp, JSON.stringify(Object.fromEntries(this.map)), { mode: 0o600 });
      fs.renameSync(tmp, this.file);
    } catch {
      /* best effort: the in-memory copy still protects this run */
    }
  }

  private prune() {
    const now = Date.now();
    for (const [k, v] of this.map) if (now - v.at > TTL_MS) this.map.delete(k);
    while (this.map.size > MAX) this.map.delete(this.map.keys().next().value!);
  }
}
