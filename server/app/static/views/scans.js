// Scansioni: live progress, quick/full scan, automatic interval, history with errors.
import { api, h, clear, card, pageHead, actionBtn, every, num, plural, dateTime, ago, until, duration, phaseLabel, toast, toastError, modal, t }
  from "../ui.js";
import { news } from "./overview.js";

const INTERVALS = [[0, "interval.manual"], [15, "interval.m15"], [30, "interval.m30"], [60, "interval.h1"],
  [180, "interval.h3"], [360, "interval.h6"], [720, "interval.h12"], [1440, "interval.day"]];

/** [[minutes, label]] for the interval select, plus the current value if it isn't one of the presets. */
export function intervalOptions(current) {
  const opts = INTERVALS.map(([m, key]) => [m, t(key)]);
  return INTERVALS.some(([m]) => m === current) ? opts : [...opts, [current, t("interval.custom", { n: current })]];
}

export function render(main) {
  const live = h("div");
  const history = h("div", {}, h("div", { class: "empty" }, h("span", { class: "spin" })));
  const interval = h("select", { style: { width: "auto" }, onchange: async () => {
    try {
      await api("/api/admin/settings", { method: "PUT", body: { scan_minutes: Number(interval.value) } });
      toast(t("interval.saved"));
    } catch (e) { toastError(e); }
  } });
  api("/api/admin/settings").then((s) => {
    clear(interval, intervalOptions(s.scan_minutes).map(([m, label]) => h("option", { value: m, selected: m === s.scan_minutes }, label)));
  }).catch(toastError);

  main.append(
    pageHead(t("nav.scans"), t("scans.subtitle"),
      actionBtn(t("scans.quick"), () => startScan(false), { kind: "primary", iconName: "scan" }),
      actionBtn(t("scans.full"), async () => {
        if (await confirmFull()) await startScan(true);
      })),
    h("div", { class: "stack" },
      live,
      card(t("scans.auto"), t("scans.autoSub"), null,
        h("div", { class: "row" }, interval)),
      card(t("scans.recent"), null, null, history)));

  let lastId = null;
  const stopLive = every(2000, async () => {
    const s = await api("/api/admin/scan");
    drawLive(live, s);
    if (s.scan_id !== lastId && !s.running) { lastId = s.scan_id; drawHistory(history, await api("/api/admin/scans")); }
  });
  return stopLive;
}

function confirmFull() {
  return new Promise((resolve) => {
    let ok = false;
    modal({
      title: t("scans.fullConfirm"), narrow: true,
      body: h("p", { class: "muted", style: { margin: 0 } }, t("scans.fullConfirmText")),
      actions: [[t("common.cancel"), () => {}, { kind: "ghost" }], [t("scans.start"), () => { ok = true; resolve(true); }, { kind: "primary" }]],
      onClose: () => { if (!ok) resolve(false); },
    });
  });
}

/** Starts a quick or full scan of every folder; also used by Settings after a metadata language change. */
export async function startScan(full) {
  const r = await api("/api/admin/scan", { method: "POST", body: { full } });
  toast(r.started ? (full ? t("scan.fullStarted") : t("scan.started")) : t("scan.alreadyRunning"));
}

function drawLive(el, s) {
  if (!s.running) {
    clear(el, card(t("scans.status"), null, null, h("div", { class: "row" },
      h("span", { class: "dot ok" }), h("span", {}, t("scans.idle")),
      h("span", { class: "spacer" }),
      h("span", { class: "muted small" }, s.next_at ? t("scan.nextAuto", { when: until(s.next_at) }) : t("scans.autoOff")))));
    return;
  }
  const pct = s.files_total ? Math.round((100 * s.files_seen) / s.files_total) : 0;
  const sub = t("scans.runningSub", { kind: s.full ? t("scans.kindFull") : t("scans.kindQuick"),
    where: s.library || t("scans.allFolders"), ago: ago(s.started_at) });
  clear(el, card(t("scans.running"), sub, null,
    h("div", { class: "row" }, h("span", { class: "dot live" }), h("strong", {}, phaseLabel(s.phase)), h("span", { class: "spacer" }),
      h("span", { class: "muted" }, s.files_total ? t("scans.progress", { seen: num(s.files_seen), total: num(s.files_total), pct }) : "")),
    h("div", { class: "bar", style: { margin: "12px 0" } }, h("div", { style: { width: `${pct}%` } })),
    h("div", { class: "muted small" }, plural(s.files_probed, "count.fileProbed"),
      s.errors.length ? ` · ${plural(s.errors.length, "count.error")}` : "")));
}

function drawHistory(el, rows) {
  if (!rows.length) { clear(el, h("p", { class: "empty" }, t("scans.none"))); return; }
  clear(el, h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, ["col.when", "col.type", "col.duration", "col.files", "col.news", "col.errors"].map((k) => h("th", {}, t(k))))),
    h("tbody", {}, rows.map((r) => h("tr", {},
      h("td", { style: { whiteSpace: "nowrap" } }, h("div", {}, dateTime(r.started_at)), h("div", { class: "faint small" }, ago(r.finished_at))),
      h("td", {}, h("span", { class: ["chip", r.trigger === "auto" ? "" : "accent"] }, r.trigger === "auto" ? t("scans.triggerAuto") : t("scans.triggerManual")),
        " ", r.full ? h("span", { class: "chip" }, t("scans.kindFull")) : null,
        r.library ? h("div", { class: "faint small", style: { marginTop: "4px" }, title: r.library },
          t("scans.onlyFolder", { name: r.library.split(/[\\/]/).filter(Boolean).pop() })) : null),
      h("td", {}, duration(r.finished_at - r.started_at)),
      h("td", {}, num(r.files_seen), r.files_probed ? h("div", { class: "faint small" }, t("scans.probed", { n: num(r.files_probed) })) : null),
      h("td", {}, news(r)),
      h("td", {}, r.errors.length
        ? h("a", { href: "javascript:void 0", onclick: () => showErrors(r) }, plural(r.errors.length, "count.error"))
        : h("span", { class: "faint" }, "—"))))))));
}

function showErrors(r) {
  modal({
    title: t("scans.errorsTitle", { when: dateTime(r.started_at) }),
    body: h("div", { class: "logs", style: { height: "auto", maxHeight: "60vh" } }, r.errors.map((e) => h("div", { class: "l ERROR" }, e))),
    actions: [[t("common.close"), () => {}, { kind: "primary" }]],
  });
}
