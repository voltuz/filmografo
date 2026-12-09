// Manutenzione: live log, database backup, image cache, restart.
import { api, h, clear, card, pageHead, btn, actionBtn, confirmDialog, toast, toastError, every, size, num, t } from "../ui.js";
import { locale } from "../i18n.js";

export function render(main) {
  const cacheInfo = h("span", { class: "muted" }, "…");
  const logs = h("div", { class: "logs" });
  const level = h("select", { style: { width: "auto" }, onchange: () => { after = 0; clear(logs); } },
    [["INFO", "maint.levelAll"], ["WARNING", "maint.levelWarning"], ["ERROR", "maint.levelError"]].map(([v, k]) => h("option", { value: v }, t(k))));
  let after = 0, paused = false;
  const pause = btn(t("maint.pause"), () => {
    paused = !paused;
    pause.lastChild.textContent = paused ? t("maint.resume") : t("maint.pause");
  }, { small: true });

  const loadCache = async () => {
    const c = await api("/api/admin/cache/images");
    cacheInfo.textContent = t("maint.cacheInfo", { size: size(c.size), n: num(c.files) });
  };
  loadCache().catch(toastError);

  main.append(
    pageHead(t("nav.maintenance"), t("maint.subtitle")),
    h("div", { class: "stack" },
      h("div", { class: "grid two" },
        card(t("maint.backup"), t("maint.backupSub"), null,
          h("a", { class: "btn primary", href: "/api/admin/backup", download: "" }, t("maint.download"))),
        card(t("maint.cache"), t("maint.cacheSub"), null,
          h("div", { class: "row" }, cacheInfo, h("span", { class: "spacer" }),
            actionBtn(t("maint.clear"), async () => {
              if (!await confirmDialog(t("maint.clearTitle"), t("maint.clearText"))) return;
              const r = await api("/api/admin/cache/images", { method: "DELETE" });
              toast(t("maint.cleared", { n: num(r.files), size: size(r.size) }));
              loadCache();
            }, { small: true })))),
      card(t("maint.restart"), t("maint.restartSub"), null,
        actionBtn(t("maint.restartBtn"), async () => {
          if (!await confirmDialog(t("maint.restartTitle"), t("maint.restartText"),
            { ok: t("maint.restartOk"), danger: true })) return;
          await api("/api/admin/restart", { method: "POST" });
          toast(t("maint.restarting"));
          await waitForServer();
          toast(t("maint.backUp"));
        }, { kind: "danger" })),
      card(t("maint.log"), t("maint.logSub"), [level, pause], logs)));

  return every(3000, async () => {
    if (paused) return;
    const rows = await api(`/api/admin/logs?after=${after}&level=${level.value}`);
    if (!rows.length) return;
    const stick = logs.scrollTop + logs.clientHeight >= logs.scrollHeight - 30;
    for (const r of rows) {
      const time = new Date(r.time * 1000).toLocaleTimeString(locale());
      logs.append(h("div", { class: ["l", r.level] }, h("time", {}, time), h("b", {}, r.level), r.message));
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
  throw new Error(t("maint.noResponse"));
}
