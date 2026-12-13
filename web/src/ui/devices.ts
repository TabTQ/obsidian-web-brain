// Settings › Devices and access: one key per device, with a scope, plus phone pairing by QR or 6-digit code.

import qrcode from "qrcode-generator";
import { api, ApiError, type Device, type DevicesInfo, type Scope } from "../api";
import { h, icon } from "../dom";
import { mcpCommand } from "./auth";
import { confirmDialog, notice, prompt } from "./modal";

const SCOPES: { value: Scope; label: string; desc: string }[] = [
  { value: "read", label: "Read only", desc: "Can read and search notes." },
  { value: "write", label: "Read and write", desc: "Can also create and edit notes. Can't change settings or git sync." },
  { value: "full", label: "Full access", desc: "Everything, including settings, git sync and device keys." },
];

const copy = (text: string) => void navigator.clipboard?.writeText(text).then(() => notice("Copied", "success", 1200));

function ago(t: number | null) {
  if (!t) return "never used";
  const s = Math.round((Date.now() - t) / 1000);
  if (s < 90) return "used just now";
  const m = Math.round(s / 60);
  if (m < 60) return `used ${m} min ago`;
  const hr = Math.round(m / 60);
  if (hr < 36) return `used ${hr} h ago`;
  return `used ${new Date(t).toLocaleDateString()}`;
}

function scopeSelect(value: Scope, onChange: (s: Scope) => void, cls = "input scope-select") {
  const sel = h("select", { class: cls, "aria-label": "Access" }, ...SCOPES.map((s) => h("option", { value: s.value, selected: s.value === value }, s.label))) as HTMLSelectElement;
  sel.addEventListener("change", () => onChange(sel.value as Scope));
  return sel;
}

/** Draw a QR code as an SVG we build ourselves (no HTML strings). */
export function qrSvg(text: string): SVGSVGElement {
  const qr = qrcode(0, "M");
  qr.addData(text);
  qr.make();
  const n = qr.getModuleCount();
  let d = "";
  for (let r = 0; r < n; r++) for (let c = 0; c < n; c++) if (qr.isDark(r, c)) d += `M${c} ${r}h1v1h-1z`;
  const NS = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(NS, "svg");
  svg.setAttribute("viewBox", `0 0 ${n} ${n}`);
  svg.setAttribute("shape-rendering", "crispEdges");
  svg.setAttribute("role", "img");
  svg.setAttribute("aria-label", "Pairing QR code");
  const path = document.createElementNS(NS, "path");
  path.setAttribute("d", d);
  path.setAttribute("fill", "#111");
  svg.append(path);
  return svg;
}

export function pairPayload(code: string) {
  return `brain://pair?url=${encodeURIComponent(location.origin)}&code=${code}`;
}

export async function devicesTab(): Promise<HTMLElement> {
  const root = h("div", null);
  let info: DevicesInfo;
  let pairing: { code: string; expiresAt: number; knownIds: Set<string>; timer: number } | null = null;
  const listEl = h("div", { class: "device-list" });
  const warnEl = h("div");
  const pairEl = h("div");
  const newKeyEl = h("div", { class: "new-key" });

  async function reload() {
    info = await api.devices();
    renderWarn();
    renderList();
  }

  function renderWarn() {
    warnEl.replaceChildren();
    if (!info.sharedToken.active) return;
    warnEl.append(
      h(
        "div",
        { class: "callout-warn" },
        icon("alert", 18),
        h(
          "div",
          { class: "grow" },
          h("div", { class: "setting-name" }, "The old shared token is still on"),
          h("div", { class: "setting-desc" }, "It has full access on every device that holds it. Once each device has its own key, turn it off. ", info.sharedToken.lastUsedAt ? `Last used ${new Date(info.sharedToken.lastUsedAt).toLocaleString()}.` : "Not used since the server started."),
        ),
        h(
          "button",
          {
            class: "btn btn-small btn-danger",
            onclick: async () => {
              if (!(await confirmDialog("Turn off the shared token?", "Devices that still use it will stop working until you give them a device key.", "Turn off", true))) return;
              await api.retireToken();
              notice("Shared token turned off", "success");
              void reload();
            },
          },
          "Turn off",
        ),
      ),
    );
  }

  function row(d: Device) {
    const phone = /phone|android|pixel|galaxy|mobile/i.test(d.name);
    const nameEl = h("div", { class: "device-name", title: "Click to rename" }, d.name);
    nameEl.addEventListener("click", async () => {
      const name = await prompt("Rename device", d.name, { okText: "Rename" });
      if (!name || name === d.name) return;
      try {
        await api.updateDevice(d.id, { name });
        void reload();
      } catch (e) {
        notice((e as Error).message, "error");
      }
    });
    return h(
      "div",
      { class: "device-row" },
      h("div", { class: "device-icon" }, icon(phone ? "phone" : "monitor", 19)),
      h("div", null, nameEl, h("div", { class: "device-meta" }, `${d.hint}… · ${ago(d.lastUsedAt)} · added ${new Date(d.createdAt).toLocaleDateString()}`)),
      scopeSelect(d.scope, async (scope) => {
        try {
          await api.updateDevice(d.id, { scope });
          notice(`${d.name} is now ${SCOPES.find((s) => s.value === scope)!.label.toLowerCase()}`, "success", 1600);
        } catch (e) {
          notice((e as Error).message, "error");
          void reload();
        }
      }),
      h(
        "button",
        {
          class: "btn btn-small btn-danger",
          onclick: async () => {
            if (!(await confirmDialog(`Revoke ${d.name}?`, "This device stops working at once. You can give it a new key later.", "Revoke", true))) return;
            try {
              await api.revokeDevice(d.id);
              notice(`${d.name} revoked`, "success");
              void reload();
            } catch (e) {
              notice((e as Error).message, "error");
            }
          },
        },
        "Revoke",
      ),
    );
  }

  function renderList() {
    listEl.replaceChildren();
    if (!info.devices.length) listEl.append(h("p", { class: "muted" }, "No device keys yet. Add one for each computer that runs Claude Code, and pair your phone below."));
    for (const d of info.devices) listEl.append(row(d));
  }

  // ----- add a key for a computer -----
  const nameInput = h("input", { class: "input", placeholder: "Device name, e.g. Work laptop", maxlength: "60" }) as HTMLInputElement;
  let newScope: Scope = "write";
  const addForm = h(
    "div",
    { class: "form-grid" },
    nameInput,
    scopeSelect(newScope, (s) => (newScope = s), "input"),
    h(
      "button",
      {
        class: "btn btn-primary",
        onclick: async () => {
          try {
            const r = await api.createDevice(nameInput.value.trim() || "New device", newScope);
            nameInput.value = "";
            showNewKey(r.key, r.device);
            void reload();
          } catch (e) {
            notice((e as Error).message, "error");
          }
        },
      },
      icon("key", 15),
      "Create key",
    ),
  );

  function showNewKey(key: string, d: Device) {
    const cmd = mcpCommand(key);
    newKeyEl.replaceChildren(
      h(
        "div",
        { class: "card" },
        h("div", { class: "setting-name" }, `Key for ${d.name}`),
        h("p", { class: "setting-desc" }, "Copy it now. It won't be shown again."),
        h("pre", { class: "token-box" }, key),
        h("div", { class: "setting-desc" }, "Run this on that device to add the brain to Claude Code:"),
        h("pre", { class: "code-box" }, cmd),
        h("div", { class: "btn-row" }, h("button", { class: "btn", onclick: () => copy(key) }, icon("copy", 14), "Copy key"), h("button", { class: "btn", onclick: () => copy(cmd) }, icon("copy", 14), "Copy command"), h("button", { class: "btn", onclick: () => newKeyEl.replaceChildren() }, "Done")),
      ),
    );
  }

  // ----- pair a phone -----
  const phoneName = h("input", { class: "input", placeholder: "Phone name, e.g. Pixel 8", maxlength: "60" }) as HTMLInputElement;
  let phoneScope: Scope = "write";

  function stopPairing() {
    if (pairing) clearInterval(pairing.timer);
    pairing = null;
  }

  function renderPairStart() {
    pairEl.replaceChildren(
      h("div", { class: "form-grid" }, phoneName, scopeSelect(phoneScope, (s) => (phoneScope = s), "input"), h("button", { class: "btn btn-soft", onclick: () => void startPairing() }, icon("phone", 15), "Pair a phone")),
      h("p", { class: "setting-desc" }, "Open the Brain app on your phone and scan the code, or type the 6 digits. The phone must be on your tailnet. Codes work once and last 10 minutes."),
    );
  }

  async function startPairing() {
    try {
      const r = await api.startPairing(phoneName.value.trim() || "Phone", phoneScope);
      stopPairing();
      const known = new Set(info.devices.map((d) => d.id));
      const countdown = h("span", { class: "muted" });
      const tick = async () => {
        if (!pairing) return;
        const left = Math.max(0, Math.round((pairing.expiresAt - Date.now()) / 1000));
        countdown.textContent = left ? `Expires in ${Math.floor(left / 60)}:${String(left % 60).padStart(2, "0")}` : "Expired";
        if (!left) {
          stopPairing();
          renderPairStart();
          notice("The pairing code expired", "info");
          return;
        }
        // Every few seconds, check whether the phone has finished pairing.
        if (left % 3 === 0) {
          try {
            const next = await api.devices();
            const added = next.devices.find((d) => !known.has(d.id));
            if (added && pairing) {
              stopPairing();
              info = next;
              renderList();
              pairEl.replaceChildren(h("div", { class: "card" }, h("div", { class: "setting-name" }, `${added.name} is paired`), h("p", { class: "setting-desc" }, "It shows in the list above. You can change its access or revoke it there."), h("button", { class: "btn", onclick: renderPairStart }, "Pair another")));
              notice(`${added.name} paired`, "success");
            }
          } catch {
            /* keep waiting */
          }
        }
      };
      pairing = { code: r.code, expiresAt: r.expiresAt, knownIds: known, timer: window.setInterval(() => void tick(), 1000) };
      const qrBox = h("div", { class: "pair-qr" });
      qrBox.append(qrSvg(pairPayload(r.code)));
      pairEl.replaceChildren(
        h(
          "div",
          { class: "card pair-card" },
          qrBox,
          h(
            "div",
            null,
            h("div", { class: "setting-name" }, "Scan with the Brain app"),
            h("div", { class: "setting-desc" }, "Or enter this code in the app, with the address ", h("code", null, location.origin), ":"),
            h("div", { class: "pair-code", "aria-label": "Pairing code " + r.code.split("").join(" ") }, r.code),
            countdown,
            h(
              "div",
              { class: "btn-row" },
              h(
                "button",
                {
                  class: "btn",
                  onclick: async () => {
                    const code = pairing?.code;
                    stopPairing();
                    renderPairStart();
                    if (code) await api.cancelPairing(code).catch(() => undefined);
                  },
                },
                "Cancel",
              ),
            ),
          ),
        ),
      );
      void tick();
    } catch (e) {
      notice(e instanceof ApiError ? e.message : String(e), "error");
    }
  }

  // Stop polling once the settings sheet closes.
  const watch = new MutationObserver(() => {
    if (!root.isConnected) {
      stopPairing();
      watch.disconnect();
    }
  });
  queueMicrotask(() => watch.observe(document.body, { childList: true, subtree: true }));

  await reload();
  renderPairStart();
  root.append(
    h("h3", null, "Devices and access"),
    h("p", { class: "muted" }, "Each computer or phone gets its own key. You can see when each was last used, limit what it can do, and revoke one without touching the others."),
    warnEl,
    listEl,
    h("h3", null, "Add a computer"),
    h("p", { class: "muted" }, SCOPES.map((s) => `${s.label}: ${s.desc}`).join(" ")),
    addForm,
    newKeyEl,
    h("h3", null, "Pair a phone"),
    pairEl,
  );
  return root;
}
