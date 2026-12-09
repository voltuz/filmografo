// Impostazioni: TMDB, metadata and panel language, subtitle sources, scan interval, the Shield's token, panel password.
import { api, h, clear, card, pageHead, btn, actionBtn, confirmDialog, toast, toastError, t } from "../ui.js";
import { lang, setLang } from "../i18n.js";
import { intervalOptions, startScan } from "./scans.js";

const PANEL_LANGUAGES = [["it", "Italiano"], ["en", "English"]];

export function render(main) {
  const body = h("div", { class: "stack" }, h("div", { class: "empty" }, h("span", { class: "spin" })));
  main.append(pageHead(t("nav.settings"), t("settings.subtitle")), body);
  api("/api/admin/settings").then((s) => draw(body, s)).catch(toastError);
}

const save = async (patch, msg = t("common.saved")) => {
  const s = await api("/api/admin/settings", { method: "PUT", body: patch });
  toast(msg);
  return s;
};

function draw(el, s) {
  // ---------- metadata
  const token = h("input", { type: "password", autocomplete: "off", placeholder: s.tmdb_token_set ? `•••••••••••• ${s.tmdb_token_hint}` : t("settings.tokenPlaceholder") });
  const metaLang = h("select", {}, Object.entries(s.languages).map(([k, label]) => h("option", { value: k, selected: k === s.language }, label)));
  let savedMetaLang = s.language;
  const panelLang = h("select", { onchange: () => changePanelLang(panelLang) },
    PANEL_LANGUAGES.map(([k, label]) => h("option", { value: k, selected: k === (s.panel_language || lang()) }, label)));
  const tmdbStatus = h("span", { class: "small" });
  const showStatus = (r) => {
    tmdbStatus.textContent = r.message;
    tmdbStatus.style.color = r.ok ? "var(--ok)" : "var(--bad)";
  };

  // ---------- subtitle sources (keys are never sent back: only "set" and the last 4 characters)
  const masked = (set, hint, empty) => (set ? `•••••••••••• ${hint || ""}`.trim() : empty);
  const osKey = h("input", { type: "password", autocomplete: "off", placeholder: masked(s.opensubtitles_api_key_set, s.opensubtitles_api_key_hint, t("settings.tokenPlaceholder")) });
  const osUser = h("input", { type: "text", autocomplete: "off", value: s.opensubtitles_user || "", placeholder: t("subs.osUser") });
  const osPass = h("input", { type: "password", autocomplete: "new-password", placeholder: s.opensubtitles_password_set ? "••••••••" : t("subs.osPassword") });
  const subdlKey = h("input", { type: "password", autocomplete: "off", placeholder: masked(s.subdl_api_key_set, s.subdl_api_key_hint, t("settings.tokenPlaceholder")) });
  const subsStatus = h("div", { class: "small", style: { display: "flex", flexDirection: "column", gap: "4px" } });
  const testSubs = async () => {
    const r = await api("/api/admin/subsources/test", { method: "POST" });
    clear(subsStatus, r.length ? r.map((x) => h("div", { style: { color: x.ok ? "var(--ok)" : "var(--bad)" } }, x.message))
      : h("div", { class: "muted" }, t("subs.noneConfigured")));
  };
  const link = (href, text) => h("a", { href, target: "_blank", rel: "noopener" }, text);

  // ---------- scans
  const interval = h("select", {}, intervalOptions(s.scan_minutes)
    .map(([m, label]) => h("option", { value: m, selected: m === s.scan_minutes }, label)));

  // ---------- app token
  // A masked text field, not type=password: browsers would offer to save it as a login.
  const appToken = h("input", { type: "text", readonly: true, value: s.app_token, class: "mono", autocomplete: "off",
    spellcheck: "false", style: { webkitTextSecurity: "disc" } });
  const setMasked = (masked) => {
    appToken.style.webkitTextSecurity = masked ? "disc" : "none";
    showTok.lastChild.textContent = masked ? t("common.show") : t("common.hide");
  };
  const showTok = btn(t("common.show"), () => setMasked(appToken.style.webkitTextSecurity === "none"), { small: true });

  // ---------- password
  const cur = h("input", { type: "password", autocomplete: "current-password", placeholder: t("settings.currentPassword") });
  const nw = h("input", { type: "password", autocomplete: "new-password", placeholder: t("settings.newPassword") });
  const nw2 = h("input", { type: "password", autocomplete: "new-password", placeholder: t("settings.repeatNew") });

  clear(el,
    card(t("settings.metadata"), t("settings.metadataSub"), null,
      h("div", { class: "form" },
        h("label", { class: "field" }, t("settings.tmdbToken"),
          h("small", {}, t("settings.tmdbTokenHelp")),
          token),
        h("div", { class: "row" },
          actionBtn(t("settings.test"), async () => showStatus(await api("/api/admin/tmdb/test", { method: "POST", body: { token: token.value || null } }))),
          actionBtn(t("settings.saveToken"), async () => {
            if (!token.value.trim()) throw new Error(t("settings.pasteFirst"));
            await save({ tmdb_token: token.value.trim() }, t("settings.tokenSaved"));
            token.value = "";
            showStatus(await api("/api/admin/tmdb/test", { method: "POST", body: {} }));
          }, { kind: "primary" }),
          tmdbStatus),
        h("label", { class: "field" }, t("settings.metadataLanguage"),
          h("small", {}, t("settings.metadataLanguageHelp")), metaLang),
        h("div", {}, actionBtn(t("settings.saveLanguage"), async () => {
          const value = metaLang.value;
          await save({ language: value }, t("settings.languageSaved"));
          if (value === savedMetaLang) return;
          savedMetaLang = value;
          offerFullScan();
        }, { kind: "primary" })),
        h("label", { class: "field" }, t("settings.panelLanguage"),
          h("small", {}, t("settings.panelLanguageHelp")), panelLang))),

    card(t("subs.sources"), t("subs.sourcesSub"), null,
      h("div", { class: "form" },
        h("label", { class: "field" }, t("subs.osKey"),
          h("small", {}, t("subs.osKeyHelp"), " ", link("https://www.opensubtitles.com/consumers", "opensubtitles.com/consumers")), osKey),
        h("div", { class: "row" }, h("div", { style: { flex: 1 } }, osUser), h("div", { style: { flex: 1 } }, osPass)),
        h("small", { class: "muted" }, t("subs.osAccountHelp")),
        h("label", { class: "field" }, t("subs.subdlKey"),
          h("small", {}, t("subs.subdlKeyHelp"), " ", link("https://subdl.com/panel/api", "subdl.com/panel/api")), subdlKey),
        h("div", { class: "row" },
          actionBtn(t("common.save"), async () => {
            const patch = { opensubtitles_user: osUser.value.trim() };
            if (osKey.value.trim()) patch.opensubtitles_api_key = osKey.value.trim();
            if (osPass.value) patch.opensubtitles_password = osPass.value;
            if (subdlKey.value.trim()) patch.subdl_api_key = subdlKey.value.trim();
            const ns = await save(patch, t("subs.saved"));
            osKey.value = osPass.value = subdlKey.value = "";
            osKey.placeholder = masked(ns.opensubtitles_api_key_set, ns.opensubtitles_api_key_hint, t("settings.tokenPlaceholder"));
            subdlKey.placeholder = masked(ns.subdl_api_key_set, ns.subdl_api_key_hint, t("settings.tokenPlaceholder"));
            if (ns.opensubtitles_password_set) osPass.placeholder = "••••••••";
            await testSubs();
          }, { kind: "primary" }),
          actionBtn(t("settings.test"), testSubs),
          actionBtn(t("subs.forget"), async () => {
            if (!await confirmDialog(t("subs.forgetTitle"), t("subs.forgetText"), { ok: t("common.remove"), danger: true })) return;
            const ns = await save({ opensubtitles_api_key: "", opensubtitles_user: "", opensubtitles_password: "", subdl_api_key: "" }, t("subs.forgotten"));
            osUser.value = "";
            osKey.placeholder = subdlKey.placeholder = t("settings.tokenPlaceholder");
            osPass.placeholder = t("subs.osPassword");
            clear(subsStatus);
            return ns;
          }, { kind: "ghost" })),
        subsStatus)),

    card(t("scans.auto"), t("settings.scanSub"), null,
      h("div", { class: "form" }, interval,
        h("div", {}, actionBtn(t("common.save"), () => save({ scan_minutes: Number(interval.value) }, t("interval.saved")), { kind: "primary" })))),

    card(t("settings.shield"), t("settings.shieldSub"), null,
      h("div", { class: "form" },
        h("div", { class: "row", style: { flexWrap: "nowrap" } }, appToken, showTok,
          btn("", async () => { await navigator.clipboard.writeText(appToken.value); toast(t("settings.tokenCopied")); },
            { small: true, iconName: "copy", title: t("settings.copy") })),
        h("p", { class: "muted small", style: { margin: 0 } }, t("settings.regenHelp")),
        h("div", {}, actionBtn(t("settings.regen"), async () => {
          if (!await confirmDialog(t("settings.regenTitle"), t("settings.regenText"),
            { ok: t("settings.regenOk"), danger: true })) return;
          const r = await api("/api/admin/token/regenerate", { method: "POST" });
          appToken.value = r.app_token;
          setMasked(false);
          toast(t("settings.regenDone"));
        }, { kind: "danger" })))),

    card(t("settings.password"), t("settings.passwordSub"), null,
      h("form", { class: "form", onsubmit: (e) => e.preventDefault() }, cur, nw, nw2,
        h("div", {}, actionBtn(t("settings.changePassword"), async () => {
          if (nw.value !== nw2.value) throw new Error(t("settings.newMismatch"));
          await api("/api/admin/password", { method: "POST", body: { current: cur.value, new: nw.value } });
          cur.value = nw.value = nw2.value = "";
          toast(t("settings.passwordChanged"));
        }, { kind: "primary" })))),

    card(t("settings.info"), null, null, h("dl", { class: "kv" },
      h("dt", {}, t("settings.version")), h("dd", {}, s.version),
      h("dt", {}, t("settings.volume")), h("dd", {}, t("settings.readOnly", { path: s.browse_root })),
      // Required by TMDB's API terms of use.
      h("dt", {}, t("settings.metadata")), h("dd", {}, tmdbCredit()))));
}

/** The TMDB credit sentence with the "TMDB" link where the translation puts {tmdb}. */
function tmdbCredit() {
  const [before, after = ""] = t("settings.tmdbCredit").split("{tmdb}");
  return [before, h("a", { href: "https://www.themoviedb.org/", target: "_blank", rel: "noopener" }, "TMDB"), after];
}

/** Only titles fetched again get the new metadata language: offer a full scan, which refreshes every title. */
async function offerFullScan() {
  if (!await confirmDialog(t("settings.refreshAllTitle"), t("settings.refreshAllText"), { ok: t("settings.refreshAllOk") })) return;
  try { await startScan(true); } catch (e) { toastError(e); }
}

/** Saves the panel language, then redraws the whole panel (sidebar + this page) in it. */
async function changePanelLang(select) {
  const prev = lang();
  setLang(select.value);
  try {
    await save({ panel_language: select.value }, t("settings.panelLanguageSaved"));
  } catch (e) {
    setLang(prev);
    select.value = prev;
    toastError(e);
    return;
  }
  window.dispatchEvent(new CustomEvent("fg:lang"));
}
