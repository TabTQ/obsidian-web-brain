// Quick search (Ctrl+K): one box for jumping to a note, searching inside notes,
// and running commands. Type ">" first to see only commands.

import { api, type TreeFile } from "../api";
import { debounce, h, highlightRanges, icon, isMd } from "../dom";
import { fuzzy, Modal } from "./modal";

export interface QuickCommand {
  name: string;
  hotkey?: string;
  run: () => void | Promise<void>;
}

interface Row {
  group: "Notes" | "In your notes" | "Commands" | "Create";
  icon: string;
  title: Node | string;
  sub?: Node | string;
  hint?: string;
  run: (newTab: boolean) => void;
}

const NOTE_LIMIT = 8;
const TEXT_LIMIT = 6;
const CMD_LIMIT = 6;

export function openQuick(opts: {
  initial?: string;
  files: () => TreeFile[];
  commands: () => QuickCommand[];
  open: (path: string, newTab: boolean, line?: number) => void;
  create: (name: string, newTab: boolean) => void;
}) {
  const m = new Modal(undefined, "modal-quick");
  const input = h("input", { class: "quick-input", type: "text", placeholder: "Search notes, text, or type > for commands", "aria-label": "Quick search", autocomplete: "off", spellcheck: "false" }) as HTMLInputElement;
  input.value = opts.initial ?? "";
  const list = h("div", { class: "quick-list", role: "listbox" });
  m.content.append(
    h("div", { class: "quick-input-row" }, icon("search", 18), input),
    list,
    h("div", { class: "quick-foot" }, h("span", null, h("kbd", null, "↑↓"), " move"), h("span", null, h("kbd", null, "↵"), " open"), h("span", null, h("kbd", null, "Ctrl ↵"), " new tab"), h("span", null, h("kbd", null, ">"), " commands")),
  );

  let rows: Row[] = [];
  let textRows: Row[] = [];
  let selected = 0;
  let seq = 0;

  const files = opts.files();
  const byRecent = [...files].sort((a, b) => b.mtime - a.mtime);
  const label = (p: string) => (isMd(p) ? p.replace(/\.md$/i, "") : p);

  function localRows(q: string): Row[] {
    const out: Row[] = [];
    if (q.startsWith(">")) {
      const cq = q.slice(1).trim();
      for (const c of opts.commands()) {
        const f = cq ? fuzzy(cq, c.name) : { score: 0, ranges: [] as [number, number][] };
        if (f) out.push({ group: "Commands", icon: "command", title: highlightRanges(c.name, f.ranges), hint: c.hotkey, run: () => void c.run(), _s: f.score } as Row & { _s: number });
      }
      return (out as (Row & { _s: number })[]).sort((a, b) => b._s - a._s);
    }
    const qt = q.trim();
    if (!qt) {
      for (const f of byRecent.slice(0, NOTE_LIMIT)) out.push({ group: "Notes", icon: "files", title: label(f.path), sub: "Recently edited", run: (nt) => opts.open(f.path, nt) });
      return out;
    }
    const notes: (Row & { _s: number })[] = [];
    for (const f of files) {
      const l = label(f.path);
      const m2 = fuzzy(qt, l);
      if (m2) notes.push({ group: "Notes", icon: "files", title: highlightRanges(l, m2.ranges), run: (nt) => opts.open(f.path, nt), _s: m2.score });
    }
    notes.sort((a, b) => b._s - a._s);
    out.push(...notes.slice(0, NOTE_LIMIT));
    const cmds: (Row & { _s: number })[] = [];
    for (const c of opts.commands()) {
      const f = fuzzy(qt, c.name);
      if (f && f.score > -1.5) cmds.push({ group: "Commands", icon: "command", title: highlightRanges(c.name, f.ranges), hint: c.hotkey, run: () => void c.run(), _s: f.score });
    }
    cmds.sort((a, b) => b._s - a._s);
    out.push(...cmds.slice(0, CMD_LIMIT));
    return out;
  }

  function render() {
    const q = input.value;
    const local = localRows(q);
    const notes = local.filter((r) => r.group === "Notes");
    const rest = local.filter((r) => r.group !== "Notes");
    rows = [...notes, ...textRows, ...rest];
    const qt = q.trim();
    if (qt && !qt.startsWith(">") && !notes.length) rows.push({ group: "Create", icon: "plus", title: `Create "${qt}"`, run: (nt) => opts.create(qt, nt) });
    if (selected >= rows.length) selected = Math.max(0, rows.length - 1);
    list.replaceChildren();
    if (!rows.length) {
      list.append(h("div", { class: "suggest-empty" }, qt ? "Nothing found." : "No notes yet."));
      return;
    }
    let lastGroup = "";
    rows.forEach((r, i) => {
      if (r.group !== lastGroup) {
        lastGroup = r.group;
        list.append(h("div", { class: "quick-group" }, r.group));
      }
      const el = h(
        "div",
        { class: "quick-item" + (i === selected ? " is-selected" : ""), role: "option", "aria-selected": String(i === selected) },
        h("span", { class: "quick-icon" }, icon(r.icon, 15)),
        h("div", { class: "quick-text" }, h("div", { class: "quick-title" }, r.title), r.sub ? h("div", { class: "quick-sub" }, r.sub) : null),
        r.hint ? h("span", { class: "quick-hint" }, r.hint) : null,
      );
      el.addEventListener("mousemove", () => {
        if (selected !== i) {
          selected = i;
          paintSelection();
        }
      });
      el.addEventListener("click", (e) => choose(i, e.ctrlKey || e.metaKey));
      list.append(el);
    });
  }

  function paintSelection() {
    list.querySelectorAll(".quick-item").forEach((el, i) => {
      el.classList.toggle("is-selected", i === selected);
      el.setAttribute("aria-selected", String(i === selected));
    });
    list.querySelectorAll(".quick-item")[selected]?.scrollIntoView({ block: "nearest" });
  }

  function choose(i: number, newTab: boolean) {
    const r = rows[i];
    if (!r) return;
    m.close();
    r.run(newTab);
  }

  // Full-text hits come from the server's ranked search, a moment after typing stops.
  const searchText = debounce(async (q: string) => {
    const mine = ++seq;
    if (!q || q.startsWith(">") || q.length < 2) {
      textRows = [];
      render();
      return;
    }
    try {
      const r = await api.search(q, TEXT_LIMIT * 3, "relevance");
      if (mine !== seq) return;
      textRows = [];
      for (const res of r.results) {
        const hit = res.matches[0];
        if (!hit) continue;
        textRows.push({
          group: "In your notes",
          icon: "search",
          title: label(res.path),
          sub: highlightRanges(hit.text.slice(0, 180), hit.ranges.filter(([, b]) => b <= 180)),
          run: (nt) => opts.open(res.path, nt, hit.line),
        });
        if (textRows.length >= TEXT_LIMIT) break;
      }
    } catch {
      textRows = [];
    }
    render();
  }, 180);

  input.addEventListener("input", () => {
    selected = 0;
    textRows = [];
    render();
    searchText(input.value.trim());
  });
  input.addEventListener("keydown", (e) => {
    if (e.key === "ArrowDown") {
      e.preventDefault();
      selected = Math.min(rows.length - 1, selected + 1);
      paintSelection();
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      selected = Math.max(0, selected - 1);
      paintSelection();
    } else if (e.key === "Enter") {
      e.preventDefault();
      choose(selected, e.ctrlKey || e.metaKey);
    }
  });
  m.onClose = () => {
    seq++;
    searchText.cancel();
  };
  m.open();
  render();
  if (input.value) searchText(input.value.trim());
  input.focus();
  input.select();
}
