// Scansioni: live progress, quick/full scan, automatic interval, history with errors.
import { api, h, clear, card, pageHead, actionBtn, every, num, plural, dateTime, ago, until, duration, phaseLabel, toast, toastError, modal }
  from "../ui.js";
import { news } from "./overview.js";

export const INTERVALS = [[0, "Solo a mano"], [15, "Ogni 15 minuti"], [30, "Ogni 30 minuti"], [60, "Ogni ora"],
  [180, "Ogni 3 ore"], [360, "Ogni 6 ore"], [720, "Ogni 12 ore"], [1440, "Una volta al giorno"]];

export function render(main) {
  const live = h("div");
  const history = h("div", {}, h("div", { class: "empty" }, h("span", { class: "spin" })));
  const interval = h("select", { style: { width: "auto" }, onchange: async () => {
    try {
      await api("/api/admin/settings", { method: "PUT", body: { scan_minutes: Number(interval.value) } });
      toast("Intervallo salvato");
    } catch (e) { toastError(e); }
  } });
  api("/api/admin/settings").then((s) => {
    const opts = INTERVALS.some(([m]) => m === s.scan_minutes) ? INTERVALS : [...INTERVALS, [s.scan_minutes, `Ogni ${s.scan_minutes} minuti`]];
    clear(interval, opts.map(([m, label]) => h("option", { value: m, selected: m === s.scan_minutes }, label)));
  }).catch(toastError);

  main.append(
    pageHead("Scansioni", "Filmografo cerca da solo i nuovi file; qui puoi anche avviarlo a mano.",
      actionBtn("Scansione rapida", () => start(false), { kind: "primary", iconName: "scan" }),
      actionBtn("Scansione completa", async () => {
        if (await confirmFull()) await start(true);
      })),
    h("div", { class: "stack" },
      live,
      card("Scansione automatica", "Quanto spesso controllare se ci sono file nuovi o cambiati.", null,
        h("div", { class: "row" }, interval)),
      card("Ultime scansioni", null, null, history)));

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
      title: "Scansione completa?", narrow: true,
      body: h("p", { class: "muted", style: { margin: 0 } },
        "Rilegge le informazioni tecniche di tutti i file (codec, audio, sottotitoli). Serve solo se qualcosa sembra sbagliato: " +
        "con molti file può richiedere parecchi minuti."),
      actions: [["Annulla", () => {}, { kind: "ghost" }], ["Avvia", () => { ok = true; resolve(true); }, { kind: "primary" }]],
      onClose: () => { if (!ok) resolve(false); },
    });
  });
}

async function start(full) {
  const r = await api("/api/admin/scan", { method: "POST", body: { full } });
  toast(r.started ? (full ? "Scansione completa avviata" : "Scansione avviata") : "C'è già una scansione in corso");
}

function drawLive(el, s) {
  if (!s.running) {
    clear(el, card("Stato", null, null, h("div", { class: "row" },
      h("span", { class: "dot ok" }), h("span", {}, "Nessuna scansione in corso"),
      h("span", { class: "spacer" }),
      h("span", { class: "muted small" }, s.next_at ? `Prossima automatica ${until(s.next_at)}` : "Scansione automatica disattivata"))));
    return;
  }
  const pct = s.files_total ? Math.round((100 * s.files_seen) / s.files_total) : 0;
  clear(el, card("Scansione in corso", `${s.full ? "Completa" : "Rapida"}${s.library ? ` · ${s.library}` : " · tutte le cartelle"} · avviata ${ago(s.started_at)}`, null,
    h("div", { class: "row" }, h("span", { class: "dot live" }), h("strong", {}, phaseLabel(s.phase)), h("span", { class: "spacer" }),
      h("span", { class: "muted" }, s.files_total ? `${num(s.files_seen)} di ${num(s.files_total)} file · ${pct}%` : "")),
    h("div", { class: "bar", style: { margin: "12px 0" } }, h("div", { style: { width: `${pct}%` } })),
    h("div", { class: "muted small" }, `${plural(s.files_probed, "file analizzato", "file analizzati")}`,
      s.errors.length ? ` · ${plural(s.errors.length, "errore", "errori")}` : "")));
}

function drawHistory(el, rows) {
  if (!rows.length) { clear(el, h("p", { class: "empty" }, "Ancora nessuna scansione.")); return; }
  clear(el, h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, ["Quando", "Tipo", "Durata", "File", "Novità", "Errori"].map((t) => h("th", {}, t)))),
    h("tbody", {}, rows.map((r) => h("tr", {},
      h("td", { style: { whiteSpace: "nowrap" } }, h("div", {}, dateTime(r.started_at)), h("div", { class: "faint small" }, ago(r.finished_at))),
      h("td", {}, h("span", { class: ["chip", r.trigger === "auto" ? "" : "accent"] }, r.trigger === "auto" ? "Automatica" : "A mano"),
        " ", r.full ? h("span", { class: "chip" }, "Completa") : null,
        r.library ? h("div", { class: "faint small", style: { marginTop: "4px" }, title: r.library },
          `Solo ${r.library.split(/[\\/]/).filter(Boolean).pop()}`) : null),
      h("td", {}, duration(r.finished_at - r.started_at)),
      h("td", {}, num(r.files_seen), r.files_probed ? h("div", { class: "faint small" }, `${num(r.files_probed)} analizzati`) : null),
      h("td", {}, news(r)),
      h("td", {}, r.errors.length
        ? h("a", { href: "javascript:void 0", onclick: () => showErrors(r) }, plural(r.errors.length, "errore", "errori"))
        : h("span", { class: "faint" }, "—"))))))));
}

function showErrors(r) {
  modal({
    title: `Errori della scansione · ${dateTime(r.started_at)}`,
    body: h("div", { class: "logs", style: { height: "auto", maxHeight: "60vh" } }, r.errors.map((e) => h("div", { class: "l ERROR" }, e))),
    actions: [["Chiudi", () => {}, { kind: "primary" }]],
  });
}
