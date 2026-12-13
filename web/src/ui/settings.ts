import { api, type Settings } from "../api";
import { clear, h, icon } from "../dom";
import { mcpCommand } from "./auth";
import { gitSetupPanel } from "./git";
import { confirmDialog, Modal, notice } from "./modal";
import { devicesTab } from "./devices";

export function openSettings(opts: { tab?: string; onChange: () => void; prefs: { livePreview: boolean; setLivePreview: (v: boolean) => void } }) {
  const m = new Modal("Settings", "modal-settings");
  const nav = h("div", { class: "settings-nav" }, h("div", { class: "settings-nav-title" }, "Settings"));
  const body = h("div", { class: "settings-body" });
  m.content.append(h("div", { class: "settings-layout" }, nav, body));
  const tabs: Record<string, () => Promise<HTMLElement> | HTMLElement> = {
    Vault: vaultTab,
    Editor: () => editorTab(opts.prefs),
    "Devices and access": devicesTab,
    "MCP access": mcpTab,
    "Git sync": () => h("div", null, h("h3", null, "Git backup & sync"), gitSetupPanel(opts.onChange)),
    Security: securityTab,
    Trash: () => trashTab(opts.onChange),
  };
  const show = async (name: string) => {
    nav.querySelectorAll(".settings-nav-item").forEach((e) => e.classList.toggle("is-active", (e as HTMLElement).dataset.tab === name));
    clear(body);
    body.append(await tabs[name]());
  };
  for (const name of Object.keys(tabs)) nav.append(h("div", { class: "settings-nav-item", dataset: { tab: name }, onclick: () => void show(name) }, name));
  m.open();
  void show(opts.tab && tabs[opts.tab] ? opts.tab : "Vault");
}

async function vaultTab() {
  const s = await api.settings();
  const field = (label: string, key: keyof Settings, desc: string, placeholder = "") => {
    const input = h("input", { class: "input", value: s[key], placeholder }) as HTMLInputElement;
    input.addEventListener("change", async () => {
      try {
        const next = await api.saveSettings({ [key]: input.value });
        input.value = next[key];
        notice("Saved", "success", 1200);
      } catch (e) {
        notice((e as Error).message, "error");
      }
    });
    return h("div", { class: "setting" }, h("div", { class: "setting-info" }, h("div", { class: "setting-name" }, label), h("div", { class: "setting-desc" }, desc)), input);
  };
  return h(
    "div",
    null,
    h("h3", null, "Daily notes"),
    field("Date format", "dailyFormat", "Moment-style format for the file name, e.g. YYYY-MM-DD.", "YYYY-MM-DD"),
    field("Folder", "dailyFolder", "Folder for new daily notes (empty = vault root).", "Journal"),
    field("Template", "dailyTemplate", "Template note applied to new daily notes.", "Templates/Daily"),
    h("h3", null, "Templates"),
    field("Template folder", "templatesFolder", "Notes in this folder are offered by “Insert template”. Variables: {{title}}, {{date}}, {{time}}, {{date:FORMAT}}, {{time:FORMAT}}.", "Templates"),
    h("h3", null, "Files"),
    field("Default location for new notes", "newNoteFolder", "Empty = vault root.", ""),
    field("Attachment folder", "attachmentFolder", "Where pasted/dropped files go (empty = vault root, ./sub = next to the note).", "Attachments"),
  );
}

function editorTab(prefs: { livePreview: boolean; setLivePreview: (v: boolean) => void }) {
  const cb = h("input", { type: "checkbox", checked: prefs.livePreview }) as HTMLInputElement;
  cb.addEventListener("change", () => prefs.setLivePreview(cb.checked));
  return h(
    "div",
    null,
    h("h3", null, "Editor"),
    h("div", { class: "setting" }, h("div", { class: "setting-info" }, h("div", { class: "setting-name" }, "Live preview"), h("div", { class: "setting-desc" }, "Render markdown while editing. Toggle per note with Ctrl/Cmd+E.")), cb),
    h("h3", null, "Shortcuts"),
    h(
      "table",
      { class: "shortcuts" },
      ...[
        ["Ctrl/Cmd + K", "Quick search: notes, text and commands"],
        ["Ctrl/Cmd + O", "Quick switcher"],
        ["Ctrl/Cmd + P", "Command palette"],
        ["Ctrl/Cmd + N", "New note"],
        ["Ctrl/Cmd + E", "Toggle live preview / source"],
        ["Ctrl/Cmd + Shift + F", "Search vault"],
        ["Ctrl/Cmd + Shift + D", "Open today's daily note"],
        ["Ctrl/Cmd + B / I / K", "Bold / italic / wikilink"],
        ["Ctrl/Cmd + F", "Find in note"],
        ["Ctrl/Cmd + W", "Close tab"],
      ].map(([k, v]) => h("tr", null, h("td", null, h("kbd", null, k)), h("td", null, v))),
    ),
  );
}

async function mcpTab() {
  const t = await api.token();
  const copy = (text: string) => void navigator.clipboard?.writeText(text).then(() => notice("Copied", "success", 1200));
  const out = h(
    "div",
    null,
    h("h3", null, "Shared memory over MCP"),
    h("p", { class: "muted" }, "Claude Code on any of your devices on the tailnet can use this vault as shared memory through ", h("code", null, location.origin + "/mcp"), ". Give each device its own key in Devices and access, so you can see where it is used and revoke one device without touching the rest."),
    h("div", { class: "setting-name" }, "Add to Claude Code (put that device's key in place of KEY)"),
    h("pre", { class: "code-box" }, mcpCommand("KEY")),
  );
  if (!t.token) {
    out.append(h("h3", null, "Old shared token"), h("p", { class: "muted" }, t.retired ? "The old shared token is turned off. Only device keys work." : "No shared token is set."));
    return out;
  }
  const tokenBox = h("pre", { class: "token-box" }, t.token);
  const cmdBox = h("pre", { class: "code-box" }, mcpCommand(t.token));
  out.append(
    h("h3", null, "Old shared token"),
    h("div", { class: "callout-warn" }, icon("alert", 18), h("div", { class: "grow" }, h("div", { class: "setting-name" }, "This token has full access"), h("div", { class: "setting-desc" }, "Every device that has it can change settings, git sync and all notes. ", t.lastUsedAt ? `Last used ${new Date(t.lastUsedAt).toLocaleString()}.` : "Not used since the server started."))),
    tokenBox,
    h("div", { class: "btn-row" }, h("button", { class: "btn", onclick: () => copy(tokenBox.textContent ?? "") }, "Copy token"), h("button", { class: "btn", onclick: () => copy(cmdBox.textContent ?? "") }, "Copy command")),
    cmdBox,
    h(
      "div",
      { class: "btn-row" },
      h(
        "button",
        {
          class: "btn",
          onclick: async () => {
            if (!(await confirmDialog("Rotate the shared token?", "Every device that uses it must be set up again with the new command."))) return;
            const r = await api.rotateToken();
            tokenBox.textContent = r.token;
            cmdBox.textContent = mcpCommand(r.token);
            notice("Token rotated", "success");
          },
        },
        "Rotate token",
      ),
      h(
        "button",
        {
          class: "btn btn-danger",
          onclick: async () => {
            if (!(await confirmDialog("Turn off the shared token?", "Devices that still use it will stop working until you give them a device key.", "Turn off", true))) return;
            await api.retireToken();
            notice("Shared token turned off", "success");
            out.replaceWith(await mcpTab());
          },
        },
        "Turn off shared token",
      ),
    ),
  );
  return out;
}

function securityTab() {
  const cur = h("input", { class: "input", type: "password", placeholder: "Current password", autocomplete: "current-password" }) as HTMLInputElement;
  const next = h("input", { class: "input", type: "password", placeholder: "New password (min 8)", autocomplete: "new-password" }) as HTMLInputElement;
  return h(
    "div",
    null,
    h("h3", null, "Change password"),
    cur,
    next,
    h(
      "div",
      { class: "btn-row" },
      h(
        "button",
        {
          class: "btn btn-primary",
          onclick: async () => {
            try {
              await api.changePassword(cur.value, next.value);
              notice("Password changed. Other sessions were signed out.", "success");
              cur.value = next.value = "";
            } catch (e) {
              notice((e as Error).message, "error");
            }
          },
        },
        "Change password",
      ),
      h("button", { class: "btn", onclick: async () => { await api.logout(); location.reload(); } }, "Log out"),
    ),
  );
}

async function trashTab(onChange: () => void) {
  const list = h("div", { class: "trash-list" });
  const render = async () => {
    clear(list);
    const items = (await api.trash()).sort((a, b) => b.mtime - a.mtime);
    if (!items.length) list.append(h("p", { class: "muted" }, "Trash is empty."));
    for (const it of items) {
      list.append(
        h(
          "div",
          { class: "trash-item" },
          h("span", null, it.path),
          h("span", { class: "muted" }, new Date(it.mtime).toLocaleString()),
          h("button", { class: "btn btn-small", onclick: async () => { try { const r = await api.restore(it.path); notice(`Restored to ${r.path}`, "success"); onChange(); void render(); } catch (e) { notice((e as Error).message, "error"); } } }, "Restore"),
        ),
      );
    }
  };
  await render();
  return h("div", null, h("h3", null, "Trash"), h("p", { class: "muted" }, "Deleted notes are kept in .trash (not synced to git; earlier versions remain in git history)."), list);
}
