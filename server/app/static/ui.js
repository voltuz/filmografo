// Small helpers shared by every view: API calls, a DOM builder, modals, toasts, formatting.
import { t, lang, locale, plural } from "./i18n.js";

export { t, plural };

export class ApiError extends Error {
  constructor(status, message) { super(message); this.status = status; }
}

/** fetch() for our JSON API. Throws ApiError with the server's message, in the panel's language (Accept-Language). */
export async function api(path, { method = "GET", body, raw = false } = {}) {
  const opts = { method, headers: { "Accept-Language": lang() }, credentials: "same-origin" };
  if (body instanceof Blob) {
    opts.headers["Content-Type"] = "application/octet-stream";
    opts.body = body;
  } else if (body !== undefined) {
    opts.headers["Content-Type"] = "application/json";
    opts.body = JSON.stringify(body);
  }
  let res;
  try {
    res = await fetch(path, opts);
  } catch (e) {
    throw new ApiError(0, t("api.unreachable"));
  }
  if (res.status === 401 && !path.startsWith("/api/admin/session") && !path.startsWith("/api/admin/login")) {
    window.dispatchEvent(new CustomEvent("fg:logout"));
  }
  if (!res.ok) {
    let msg = t("api.error", { status: res.status });
    try { const j = await res.json(); if (j.detail) msg = typeof j.detail === "string" ? j.detail : JSON.stringify(j.detail); } catch {}
    throw new ApiError(res.status, msg);
  }
  if (raw) return res;
  const text = await res.text();
  return text ? JSON.parse(text) : null;
}

/** h("div", {class: "x", onclick}, child, [children], "text") → Element. Strings become text (no HTML). */
export function h(tag, attrs, ...children) {
  const svg = tag.startsWith("svg:");
  const el = svg ? document.createElementNS("http://www.w3.org/2000/svg", tag.slice(4)) : document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v === null || v === undefined || v === false) continue;
    if (k.startsWith("on") && typeof v === "function") el.addEventListener(k.slice(2), v);
    else if (k === "class") el.setAttribute("class", Array.isArray(v) ? v.filter(Boolean).join(" ") : v);
    else if (k === "style" && typeof v === "object") Object.assign(el.style, v);
    else if (k === "value" && !svg) el.value = v;
    else if (k === "checked" || k === "disabled" || k === "selected") el[k] = !!v;
    else el.setAttribute(k, v === true ? "" : v);
  }
  append(el, children);
  return el;
}

function append(el, children) {
  for (const c of children) {
    if (c === null || c === undefined || c === false) continue;
    if (Array.isArray(c)) append(el, c);
    else el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
}

export function clear(el, ...children) { el.replaceChildren(); append(el, children); return el; }

// ---------------------------------------------------------------- icons (Material Symbols paths)
const ICONS = {
  home: "M4 21V9l8-6 8 6v12h-6v-7h-4v7z",
  folder: "M4 20q-.825 0-1.412-.587Q2 18.825 2 18V6q0-.825.588-1.412Q3.175 4 4 4h6l2 2h8q.825 0 1.413.588Q22 7.175 22 8v10q0 .825-.587 1.413Q20.825 20 20 20Z",
  scan: "M12 20q-3.35 0-5.675-2.325Q4 15.35 4 12q0-3.35 2.325-5.675Q8.65 4 12 4q1.725 0 3.3.713 1.575.712 2.7 2.037V4h2v7h-7V9h4.2q-.8-1.4-2.187-2.2Q13.625 6 12 6 9.5 6 7.75 7.75T6 12q0 2.5 1.75 4.25T12 18q1.925 0 3.475-1.1T17.65 14h2.1q-.7 2.65-2.85 4.325Q14.75 20 12 20Z",
  movie: "M18 4l2 4h-3l-2-4h-2l2 4h-3l-2-4H8l2 4H7L5 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V4h-4z",
  list: "M3 18v-2h12v2Zm0-5v-2h18v2Zm0-5V6h18v2Z",
  settings: "m9.25 22-.4-3.2q-.325-.125-.612-.3-.288-.175-.563-.375L4.7 19.375l-2.75-4.75 2.575-1.95Q4.5 12.5 4.5 12.337v-.675q0-.162.025-.337L1.95 9.375l2.75-4.75 2.975 1.25q.275-.2.575-.375.3-.175.6-.3l.4-3.2h5.5l.4 3.2q.325.125.613.3.287.175.562.375l2.975-1.25 2.75 4.75-2.575 1.95q.025.175.025.337v.675q0 .163-.05.338l2.575 1.95-2.75 4.75-2.95-1.25q-.275.2-.575.375-.3.175-.6.3l-.4 3.2Zm2.8-6.5q1.45 0 2.475-1.025Q15.55 13.45 15.55 12q0-1.45-1.025-2.475Q13.5 8.5 12.05 8.5q-1.475 0-2.488 1.025Q8.55 10.55 8.55 12q0 1.45 1.012 2.475Q10.575 15.5 12.05 15.5Z",
  tools: "M22.7 19l-9.1-9.1c.9-2.3.4-5-1.5-6.9-2-2-5-2.4-7.4-1.3L9 6 6 9 1.6 4.7C.4 7.1.9 10.1 2.9 12.1c1.9 1.9 4.6 2.4 6.9 1.5l9.1 9.1c.4.4 1 .4 1.4 0l2.3-2.3c.5-.4.5-1.1.1-1.4z",
  play: "M8 19V5l11 7Z",
  speed: "M20.38 8.57l-1.23 1.85a8 8 0 0 1-.22 7.58H5.07A8 8 0 0 1 15.58 6.85l1.85-1.23A10 10 0 0 0 3.35 19a2 2 0 0 0 1.72 1h13.85a2 2 0 0 0 1.74-1 10 10 0 0 0-.27-10.44zm-9.79 6.84a2 2 0 0 0 2.83 0l5.66-8.49-8.49 5.66a2 2 0 0 0 0 2.83z",
  add: "M11 19v-6H5v-2h6V5h2v6h6v2h-6v6Z",
  del: "M7 21q-.825 0-1.412-.587Q5 19.825 5 19V6H4V4h5V3h6v1h5v2h-1v13q0 .825-.587 1.413Q17.825 21 17 21Zm2-4h2V8H9Zm4 0h2V8h-2Z",
  back: "M10 22 0 12 10 2l1.775 1.775L3.55 12l8.225 8.225Z",
  up: "M11 20V7.825l-5.6 5.6L4 12l8-8 8 8-1.4 1.425-5.6-5.6V20Z",
  edit: "M5 19h1.425L16.2 9.225 14.775 7.8 5 17.575ZM3 21v-4.25L16.2 3.575q.3-.275.663-.425.362-.15.762-.15t.775.15q.375.15.65.45L20.425 5q.3.275.437.65T21 6.4q0 .4-.138.763-.137.362-.437.662L7.25 21Z",
  logout: "M5 21q-.825 0-1.412-.587Q3 19.825 3 19V5q0-.825.588-1.413Q4.175 3 5 3h7v2H5v14h7v2Zm11-4-1.375-1.45 2.55-2.55H9v-2h8.175l-2.55-2.55L16 7l5 5Z",
  copy: "M9 18q-.825 0-1.412-.587Q7 16.825 7 16V4q0-.825.588-1.413Q8.175 2 9 2h9q.825 0 1.413.587Q20 3.175 20 4v12q0 .825-.587 1.413Q18.825 18 18 18Zm-4 4q-.825 0-1.412-.587Q3 20.825 3 20V6h2v14h11v2Z",
  link: "M11 17H7q-2.075 0-3.537-1.463Q2 14.075 2 12t1.463-3.538Q4.925 7 7 7h4v2H7q-1.25 0-2.125.875T4 12q0 1.25.875 2.125T7 15h4Zm-3-4v-2h8v2Zm5 4v-2h4q1.25 0 2.125-.875T20 12q0-1.25-.875-2.125T17 9h-4V7h4q2.075 0 3.538 1.462Q22 9.925 22 12q0 2.075-1.462 3.537Q19.075 17 17 17Z",
  download: "M12 16l-5-5 1.4-1.45 2.6 2.6V4h2v8.15l2.6-2.6L17 11Zm-6 4q-.825 0-1.412-.587Q4 18.825 4 18v-3h2v3h12v-3h2v3q0 .825-.587 1.413Q18.825 20 18 20Z",
};

export function icon(name, cls) {
  return h("svg:svg", { viewBox: "0 0 24 24", fill: "currentColor", class: cls, "aria-hidden": "true" },
    h("svg:path", { d: ICONS[name] || ICONS.home, "fill-rule": "evenodd" }));
}

export function btn(label, onclick, { kind = "", iconName, small = false, title, disabled } = {}) {
  return h("button", { class: ["btn", kind, small && "small", !label && "icon"], onclick, title, disabled, type: "button" },
    iconName && icon(iconName), label);
}

/** A button that shows a spinner and disables itself while the async action runs. */
export function actionBtn(label, action, opts = {}) {
  const b = btn(label, async () => {
    b.disabled = true;
    const old = [...b.childNodes];
    b.replaceChildren(h("span", { class: "spin" }), label);
    try { await action(); } catch (e) { toastError(e); } finally {
      if (b.isConnected) { b.disabled = false; b.replaceChildren(...old); }
    }
  }, opts);
  return b;
}

// ---------------------------------------------------------------- toasts & modals
export function toast(message, kind = "ok") {
  const t = h("div", { class: ["toast", kind === "error" && "error"] }, message);
  document.getElementById("toasts").append(t);
  setTimeout(() => t.remove(), kind === "error" ? 7000 : 4000);
}
export const toastError = (e) => toast(e?.message || String(e), "error");

/** modal({title, body, actions: [[label, fn, opts]], narrow}) → {close}. Esc / click outside closes it. */
export function modal({ title, body, actions = [], narrow = false, onClose }) {
  const close = () => { overlay.remove(); document.removeEventListener("keydown", onKey); onClose?.(); };
  const onKey = (e) => { if (e.key === "Escape") close(); };
  const box = h("div", { class: ["modal", narrow && "narrow"], role: "dialog", "aria-modal": "true" },
    title && h("h2", {}, title), body,
    actions.length ? h("div", { class: "foot" }, actions.map(([label, fn, opts]) =>
      (opts?.async ? actionBtn : btn)(label, async () => { if ((await fn?.()) !== false) close(); }, opts))) : null);
  const overlay = h("div", { class: "overlay", onmousedown: (e) => { if (e.target === overlay) close(); } }, box);
  document.body.append(overlay);
  document.addEventListener("keydown", onKey);
  setTimeout(() => box.querySelector("input, select, textarea, .btn.primary")?.focus(), 30);
  return { close, box };
}

export function confirmDialog(title, text, { ok = t("common.confirm"), danger = false } = {}) {
  return new Promise((resolve) => {
    let done = false;
    modal({
      title, narrow: true, body: h("p", { class: "muted", style: { margin: 0 } }, text),
      actions: [[t("common.cancel"), () => {}, { kind: "ghost" }], [ok, () => { done = true; resolve(true); }, { kind: danger ? "danger" : "primary" }]],
      onClose: () => { if (!done) resolve(false); },
    });
  });
}

// ---------------------------------------------------------------- formatting (panel language)
const nf = { format: (n) => new Intl.NumberFormat(locale(), { maximumFractionDigits: 1 }).format(n) };
export const num = (n) => new Intl.NumberFormat(locale()).format(n ?? 0);

export function size(bytes) {
  if (!bytes) return "0 B";
  const u = ["B", "KB", "MB", "GB", "TB"];
  const i = Math.min(u.length - 1, Math.floor(Math.log(bytes) / Math.log(1024)));
  return `${nf.format(bytes / 1024 ** i)} ${u[i]}`;
}

export function dateTime(ts) {
  if (!ts) return "—";
  return new Date(ts * 1000).toLocaleString(locale(), { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
}

export function ago(ts) {
  if (!ts) return t("time.never");
  const s = Math.round(Date.now() / 1000 - ts);
  if (s < 0) return inTime(-s);
  if (s < 45) return t("time.now");
  if (s < 3600) return t("time.minAgo", { n: Math.round(s / 60) });
  if (s < 86400) return t("time.hAgo", { n: Math.round(s / 3600) });
  if (s < 86400 * 7) { const d = Math.round(s / 86400); return d === 1 ? t("time.yesterday") : t("time.daysAgo", { n: d }); }
  return dateTime(ts);
}

function inTime(s) {
  if (s < 60) return t("time.inSeconds");
  if (s < 3600) return t("time.inMin", { n: Math.round(s / 60) });
  return t("time.inH", { n: nf.format(s / 3600) });
}
export const until = (ts) => (ts ? inTime(Math.max(0, Math.round(ts - Date.now() / 1000))) : "—");

export function clock(ms) {
  const t = Math.floor((ms || 0) / 1000), hh = Math.floor(t / 3600), mm = Math.floor((t % 3600) / 60), ss = t % 60;
  return hh ? `${hh}:${String(mm).padStart(2, "0")}:${String(ss).padStart(2, "0")}` : `${mm}:${String(ss).padStart(2, "0")}`;
}

export function duration(seconds) {
  const s = Math.round(seconds || 0);
  if (s < 60) return t("time.sec", { s });
  const m = Math.floor(s / 60);
  if (m >= 60) return t("time.hourMin", { h: Math.floor(m / 60), m: m % 60 });
  return s % 60 ? t("time.minSec", { m, s: s % 60 }) : t("time.min", { m });
}

export function pageHead(title, subtitle, ...actions) {
  return h("div", { class: "page-head" },
    h("div", {}, h("h1", {}, title), subtitle && h("p", {}, subtitle)),
    actions.length ? h("div", { class: "actions" }, actions) : null);
}

export function card(title, subtitle, actions, ...body) {
  return h("section", { class: "card" },
    (title || actions) && h("div", { class: "card-head" },
      h("div", {}, title && h("h2", {}, title), subtitle && h("p", {}, subtitle)),
      actions && h("div", { class: "row" }, actions)),
    body);
}

const PHASES = ["discovery", "probing", "extras", "cleanup", "idle"];
export const phaseLabel = (p) => (PHASES.includes(p) ? t(`phase.${p}`) : p);

export function poster(src, title, cls = "thumb") {
  return src ? h("img", { src, alt: "", class: cls, loading: "lazy" }) : h("div", { class: [cls, "ph"] }, "");
}

/** Repeats fn every `ms` while the view is shown; returns a stop function. */
export function every(ms, fn) {
  let stopped = false, timer;
  const tick = async () => {
    if (stopped) return;
    try { await fn(); } catch (e) { if (!(e instanceof ApiError && e.status === 401)) console.warn(e); }
    if (!stopped) timer = setTimeout(tick, document.hidden ? ms * 4 : ms);
  };
  tick();
  return () => { stopped = true; clearTimeout(timer); };
}
