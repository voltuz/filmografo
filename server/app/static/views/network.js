// Connessione: the connection test from this browser, and the history of every test (Shield included).
import { api, h, clear, card, pageHead, actionBtn, toastError, dateTime, ago, t } from "../ui.js";
import { locale } from "../i18n.js";

const DOWNLOAD_S = 8, UPLOAD_S = 5, BIN_MS = 250;
const ICON = { ok: "✓", warn: "!", bad: "✕", info: "i" };
const fmt = (x) => (x == null ? "—" : x >= 10 ? Math.round(x).toLocaleString(locale()) : x.toLocaleString(locale(), { maximumFractionDigits: 1 }));

export function render(main) {
  const live = h("div");
  const result = h("div");
  const history = h("div", {}, h("div", { class: "empty" }, h("span", { class: "spin" })));
  let running = false;

  const loadHistory = async () => {
    const rows = await api("/api/speedtest/history?limit=30");
    drawHistory(history, rows, (r) => drawReport(result, r));
    if (!result.childElementCount && rows.length) drawReport(result, rows[0], true);
  };

  main.append(
    pageHead(t("nav.network"), t("network.subtitle"),
      actionBtn(t("network.start"), async () => {
        if (running) return;
        running = true;
        try {
          const r = await runTest((p) => drawProgress(live, p));
          clear(live);
          drawReport(result, r);
          loadHistory();
        } catch (e) {
          clear(live);
          throw e;
        } finally { running = false; }
      }, { kind: "primary", iconName: "scan" })),
    h("div", { class: "stack" }, live, result, card(t("network.history"), t("network.historySub"), null, history)));
  loadHistory().catch(toastError);
}

// ---------------------------------------------------------------- the test (browser side)
async function runTest(progress) {
  const ua = navigator.userAgent;
  const browser = /Edg\//.test(ua) ? "Edge" : /Chrome\//.test(ua) ? "Chrome" : /Firefox\//.test(ua) ? "Firefox" : /Safari\//.test(ua) ? "Safari" : "";
  const phone = /iPhone/.test(ua) ? "iPhone" : /iPad/.test(ua) ? "iPad" : /Android/.test(ua) ? "Android" : null;
  const device = [phone || (/Windows/.test(ua) ? "Windows" : /Mac OS/.test(ua) ? "Mac" : null), browser].filter(Boolean).join(" · ");
  const s = await api("/api/speedtest/start", { method: "POST", body: { client: "browser", device } });

  progress({ step: 1, label: t("network.stepLatency") });
  const ping = async () => {
    const t = performance.now();
    const r = await fetch(`/api/speedtest/ping?n=${Math.random()}`, { cache: "no-store", credentials: "same-origin" });
    await r.arrayBuffer();
    if (!r.ok) throw new Error(r.status);
    return performance.now() - t;
  };
  const pings = [];
  let failed = 0;
  for (let i = 0; i < 15; i++) { try { pings.push(await ping()); } catch { failed++; } }

  progress({ step: 2, label: t("network.stepDownload") });
  const bins = [];
  let stop = false;
  const loadedPings = [];
  const pinger = (async () => {
    while (!stop) {
      try { loadedPings.push(await ping()); } catch { failed++; }
      await new Promise((r) => setTimeout(r, 200));
    }
  })();
  try {
    const res = await fetch(`/api/speedtest/download?id=${s.id}&seconds=${DOWNLOAD_S}`, { cache: "no-store", credentials: "same-origin" });
    if (!res.ok) throw new Error(`download: ${res.status}`);
    const reader = res.body.getReader();
    let t0 = 0, last = 0;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      const now = performance.now();
      if (!t0) t0 = now;
      const i = Math.floor((now - t0) / BIN_MS);
      while (bins.length <= i) bins.push(0);
      bins[i] += value.byteLength;
      if (now - last > 300 && i >= 1) {
        last = now;
        const k = Math.min(i, 4);
        const bytes = bins.slice(i - k, i).reduce((a, b) => a + b, 0);
        progress({ step: 2, label: t("network.stepDownload"), mbps: (bytes * 8) / (k * BIN_MS / 1000) / 1e6 });
      }
    }
  } finally {
    stop = true;
    await pinger;
  }

  progress({ step: 3, label: t("network.stepUpload") });
  // Browsers can't stream a request body over HTTP/1.1: send 16 MB blocks until the time is up.
  const block = new Uint8Array(16 << 20);
  for (let o = 0; o < block.length; o += 65536) crypto.getRandomValues(block.subarray(o, o + 65536));
  const blob = new Blob([block]);
  let upBytes = 0, upSeconds = 0;
  const upEnd = performance.now() + UPLOAD_S * 1000;
  while (performance.now() < upEnd) {
    const r = await api(`/api/speedtest/upload?id=${s.id}`, { method: "POST", body: blob });
    upBytes += r.bytes;
    upSeconds += r.seconds;
    progress({ step: 3, label: t("network.stepUpload"), mbps: (upBytes * 8) / upSeconds / 1e6 });
  }

  progress({ step: 4, label: t("network.stepDisk") });
  try { await api(`/api/speedtest/disk?id=${s.id}`); } catch {}

  progress({ step: 5, label: t("network.stepResult") });
  return api(`/api/speedtest/finish?id=${s.id}`, { method: "POST", body: {
    ping_ms: pings, ping_failed: failed, loaded_ping_ms: loadedPings, download_bins: bins, bin_ms: BIN_MS,
    upload_bytes: upBytes, upload_seconds: upSeconds } });
}

// ---------------------------------------------------------------- drawing
function drawProgress(el, p) {
  clear(el, card(null, null, null,
    h("div", { class: "row" }, h("span", { class: "spin" }), h("strong", {}, p.label), h("span", { class: "spacer" }),
      h("span", { class: "muted small" }, t("network.step", { step: p.step, total: 5 }))),
    h("div", { class: "bar", style: { margin: "14px 0" } }, h("div", { style: { width: `${(p.step / 5) * 100}%` } })),
    p.mbps != null ? h("div", { style: { font: "500 52px var(--serif)" } }, fmt(p.mbps), h("span", { class: "muted", style: { fontSize: "20px" } }, " Mb/s")) : null));
}

const LEVEL_CLASS = { ok: "ok", warn: "warn", bad: "bad", info: "" };
const VERDICTS = ["ok", "warn", "bad"];

function drawReport(el, r, previous = false) {
  const net = r.network;
  const netText = !net ? null : net.type === "ethernet" ? t("network.wired") : net.type === "wifi"
    ? ["Wi-Fi", net.freq_mhz ? `${fmt(net.freq_mhz >= 5925 ? 6 : net.freq_mhz >= 4900 ? 5 : 2.4)} GHz` : null,
      net.rssi != null ? `${net.rssi} dBm` : null].filter(Boolean).join(" · ") : t("network.other");
  // Main number in the tile, the rest small next to it (a long value would spill out of the tile).
  const loss = r.loss_pct != null ? `${fmt(r.loss_pct)}%` : r.retrans_pct != null ? `${fmt(r.retrans_pct)}%` : "—";
  const lossUnit = r.loss_pct != null
    ? (r.loss_loaded_pct != null ? t("network.underLoad", { pct: fmt(r.loss_loaded_pct) }) : "")
    : r.retrans_pct != null ? t("network.retransmitted") : "";
  const stat = (label, value, unit) => h("div", { class: "stat" }, h("div", { class: "n" }, value,
    unit ? h("span", { class: "muted", style: { fontSize: "15px" } }, ` ${unit}`) : null), h("div", { class: "l" }, label));
  clear(el, card(r.verdict.title,
    `${previous ? `${t("network.lastTest")} · ` : ""}${r.client === "shield" ? "Shield" : t("network.browser")}${r.device ? ` (${r.device})` : ""} · ${dateTime(r.time)}`, null,
    h("div", { class: "grid stats wide", style: { marginBottom: "18px" } },
      stat("Download", fmt(r.download_mbps), "Mb/s"),
      stat(t("network.slowestSecond"), fmt(r.download_worst_mbps), "Mb/s"),
      stat("Upload", fmt(r.upload_mbps), "Mb/s"),
      stat(t("network.latency"), fmt(r.latency?.avg), "ms"),
      stat("Jitter", fmt(r.latency?.jitter), "ms"),
      stat(t("network.loaded"), fmt(r.loaded_latency?.avg), "ms"),
      stat(r.loss_pct != null ? t("network.packetLoss") : t("network.tcpLoss"), loss, lossUnit),
      stat(t("network.disk"), fmt(r.disk?.mbps), "Mb/s"),
      netText ? stat(t("network.net"), netText, net?.link_mbps ? `${net.link_mbps} Mb/s` : "") : null),
    h("div", { class: "list" }, r.findings.map((f) => h("div", { class: "item" },
      h("span", { class: ["chip", LEVEL_CLASS[f.level]], style: { minWidth: "28px", justifyContent: "center" } }, ICON[f.level]),
      h("div", { class: "grow" }, h("div", { style: { fontWeight: 800 } }, f.title),
        f.detail ? h("div", { class: "muted small", style: { whiteSpace: "normal" } }, f.detail) : null))))));
}

function drawHistory(el, rows, open) {
  if (!rows.length) { clear(el, h("p", { class: "empty" }, t("network.none"))); return; }
  clear(el, h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, [t("col.when"), t("col.from"), "Download", t("col.slowest"), t("col.latency"), t("col.loss"), t("col.result")].map((label) => h("th", {}, label)))),
    h("tbody", {}, rows.map((r) => h("tr", { class: "click", onclick: () => { open(r); window.scrollTo({ top: 0, behavior: "smooth" }); } },
      h("td", { style: { whiteSpace: "nowrap" } }, dateTime(r.time), h("div", { class: "faint small" }, ago(r.time))),
      h("td", {}, r.client === "shield" ? "Shield" : t("network.browser"), r.device ? h("div", { class: "faint small" }, r.device) : null),
      h("td", {}, `${fmt(r.download_mbps)} Mb/s`),
      h("td", {}, `${fmt(r.download_worst_mbps)} Mb/s`),
      h("td", {}, `${fmt(r.latency?.avg)} ms`),
      h("td", {}, r.loss_pct != null ? `${fmt(Math.max(r.loss_pct, r.loss_loaded_pct || 0))}%` : r.retrans_pct != null ? `${fmt(r.retrans_pct)}% TCP` : "—"),
      h("td", {}, h("span", { class: ["chip", LEVEL_CLASS[r.verdict.level]] },
        VERDICTS.includes(r.verdict.level) ? t(`verdict.${r.verdict.level}`) : undefined))))))));
}
