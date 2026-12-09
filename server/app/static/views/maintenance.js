// Manutenzione: live log, database backup, image cache, restart.
import { api, h, clear, card, pageHead, btn, actionBtn, confirmDialog, toast, toastError, every, size, num } from "../ui.js";

export function render(main) {
  const cacheInfo = h("span", { class: "muted" }, "…");
  const logs = h("div", { class: "logs" });
  const level = h("select", { style: { width: "auto" }, onchange: () => { after = 0; clear(logs); } },
    [["INFO", "Tutto"], ["WARNING", "Avvisi ed errori"], ["ERROR", "Solo errori"]].map(([v, l]) => h("option", { value: v }, l)));
  let after = 0, paused = false;
  const pause = btn("Pausa", () => {
    paused = !paused;
    pause.lastChild.textContent = paused ? "Riprendi" : "Pausa";
  }, { small: true });

  const loadCache = async () => {
    const c = await api("/api/admin/cache/images");
    cacheInfo.textContent = `${size(c.size)} · ${num(c.files)} immagini`;
  };
  loadCache().catch(toastError);

  main.append(
    pageHead("Manutenzione", "Registro, backup e pulizia."),
    h("div", { class: "stack" },
      h("div", { class: "grid two" },
        card("Backup del database", "Progressi, liste, abbinamenti e impostazioni in un unico file.", null,
          h("a", { class: "btn primary", href: "/api/admin/backup", download: "" }, "Scarica backup")),
        card("Immagini in cache", "Locandine e sfondi scaricati da TMDB. Svuotandola vengono riscaricati quando servono.", null,
          h("div", { class: "row" }, cacheInfo, h("span", { class: "spacer" }),
            actionBtn("Svuota", async () => {
              if (!await confirmDialog("Svuotare la cache delle immagini?", "Il Shield le riscaricherà man mano, un po' più lentamente la prima volta.")) return;
              const r = await api("/api/admin/cache/images", { method: "DELETE" });
              toast(`${num(r.files)} immagini eliminate (${size(r.size)})`);
              loadCache();
            }, { small: true })))),
      card("Riavvio", "Riavvia il server Filmografo (non il NAS). Il Shield si ricollega da solo dopo pochi secondi.", null,
        actionBtn("Riavvia server", async () => {
          if (!await confirmDialog("Riavviare il server?", "Se stai guardando qualcosa sul Shield, la riproduzione si interromperà per qualche secondo.",
            { ok: "Riavvia", danger: true })) return;
          await api("/api/admin/restart", { method: "POST" });
          toast("Riavvio in corso…");
          await waitForServer();
          toast("Server di nuovo attivo");
        }, { kind: "danger" })),
      card("Registro del server", "Le ultime righe scritte dal server, in tempo reale.", [level, pause], logs)));

  return every(3000, async () => {
    if (paused) return;
    const rows = await api(`/api/admin/logs?after=${after}&level=${level.value}`);
    if (!rows.length) return;
    const stick = logs.scrollTop + logs.clientHeight >= logs.scrollHeight - 30;
    for (const r of rows) {
      const t = new Date(r.time * 1000).toLocaleTimeString("it-IT");
      logs.append(h("div", { class: ["l", r.level] }, h("time", {}, t), h("b", {}, r.level), r.message));
      after = r.seq;
    }
    while (logs.childElementCount > 2000) logs.firstChild.remove();
    if (stick) logs.scrollTop = logs.scrollHeight;
  });
}

async function waitForServer() {
  await new Promise((r) => setTimeout(r, 2500));
  for (let i = 0; i < 60; i++) {
    try { const res = await fetch("/api/ping", { cache: "no-store" }); if (res.ok) return; } catch {}
    await new Promise((r) => setTimeout(r, 1000));
  }
  throw new Error("Il server non risponde: controlla Container Manager sul NAS");
}
