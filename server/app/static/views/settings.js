// Impostazioni: TMDB, language, scan interval, the Shield's token, panel password.
import { api, h, clear, card, pageHead, btn, actionBtn, confirmDialog, toast, toastError } from "../ui.js";
import { INTERVALS } from "./scans.js";

export function render(main) {
  const body = h("div", { class: "stack" }, h("div", { class: "empty" }, h("span", { class: "spin" })));
  main.append(pageHead("Impostazioni", "Le modifiche valgono subito, senza riavviare il server."), body);
  api("/api/admin/settings").then((s) => draw(body, s)).catch(toastError);
}

const save = async (patch, msg = "Salvato") => {
  const s = await api("/api/admin/settings", { method: "PUT", body: patch });
  toast(msg);
  return s;
};

function draw(el, s) {
  // ---------- metadata
  const token = h("input", { type: "password", autocomplete: "off", placeholder: s.tmdb_token_set ? `•••••••••••• ${s.tmdb_token_hint}` : "Incolla il token qui" });
  const lang = h("select", {}, Object.entries(s.languages).map(([k, label]) => h("option", { value: k, selected: k === s.language }, label)));
  const tmdbStatus = h("span", { class: "small" });
  const showStatus = (r) => {
    tmdbStatus.textContent = r.message;
    tmdbStatus.style.color = r.ok ? "var(--ok)" : "var(--bad)";
  };

  // ---------- scans
  const interval = h("select", {}, (INTERVALS.some(([m]) => m === s.scan_minutes) ? INTERVALS : [...INTERVALS, [s.scan_minutes, `Ogni ${s.scan_minutes} minuti`]])
    .map(([m, label]) => h("option", { value: m, selected: m === s.scan_minutes }, label)));

  // ---------- app token
  // A masked text field, not type=password: browsers would offer to save it as a login.
  const appToken = h("input", { type: "text", readonly: true, value: s.app_token, class: "mono", autocomplete: "off",
    spellcheck: "false", style: { webkitTextSecurity: "disc" } });
  const setMasked = (masked) => {
    appToken.style.webkitTextSecurity = masked ? "disc" : "none";
    showTok.lastChild.textContent = masked ? "Mostra" : "Nascondi";
  };
  const showTok = btn("Mostra", () => setMasked(appToken.style.webkitTextSecurity === "none"), { small: true });

  // ---------- password
  const cur = h("input", { type: "password", autocomplete: "current-password", placeholder: "Password attuale" });
  const nw = h("input", { type: "password", autocomplete: "new-password", placeholder: "Nuova password (almeno 6 caratteri)" });
  const nw2 = h("input", { type: "password", autocomplete: "new-password", placeholder: "Ripeti la nuova password" });

  clear(el,
    card("Metadati", "Titoli, trame, locandine e cast arrivano da TMDB (themoviedb.org).", null,
      h("div", { class: "form" },
        h("label", { class: "field" }, "Token TMDB",
          h("small", {}, "Il “Token di accesso in lettura alle API” da themoviedb.org → Impostazioni → API."),
          token),
        h("div", { class: "row" },
          actionBtn("Prova", async () => showStatus(await api("/api/admin/tmdb/test", { method: "POST", body: { token: token.value || null } }))),
          actionBtn("Salva token", async () => {
            if (!token.value.trim()) throw new Error("Incolla prima il token");
            await save({ tmdb_token: token.value.trim() }, "Token TMDB salvato");
            token.value = "";
            showStatus(await api("/api/admin/tmdb/test", { method: "POST", body: {} }));
          }, { kind: "primary" }),
          tmdbStatus),
        h("label", { class: "field" }, "Lingua dei metadati",
          h("small", {}, "Vale per i titoli nuovi o aggiornati; quando una trama manca si usa l'inglese."), lang),
        h("div", {}, actionBtn("Salva lingua", () => save({ language: lang.value }, "Lingua salvata"), { kind: "primary" })))),

    card("Scansione automatica", "Quanto spesso cercare file nuovi nelle cartelle.", null,
      h("div", { class: "form" }, interval,
        h("div", {}, actionBtn("Salva", () => save({ scan_minutes: Number(interval.value) }, "Intervallo salvato"), { kind: "primary" })))),

    card("Accesso del Shield", "Il codice segreto che l'app sul Shield invia al server.", null,
      h("div", { class: "form" },
        h("div", { class: "row", style: { flexWrap: "nowrap" } }, appToken, showTok,
          btn("", async () => { await navigator.clipboard.writeText(appToken.value); toast("Token copiato"); },
            { small: true, iconName: "copy", title: "Copia" })),
        h("p", { class: "muted small", style: { margin: 0 } },
          "Se lo rigeneri, il Shield smette di funzionare finché non lo reinserisci (Impostazioni → Cambia server sul Shield, " +
          "oppure deploy/install-shield.sh dal PC)."),
        h("div", {}, actionBtn("Rigenera token", async () => {
          if (!await confirmDialog("Rigenerare il token?",
            "Il Shield verrà scollegato finché non inserisci il nuovo token. Fallo solo se pensi che il token sia finito in mani sbagliate.",
            { ok: "Rigenera", danger: true })) return;
          const r = await api("/api/admin/token/regenerate", { method: "POST" });
          appToken.value = r.app_token;
          setMasked(false);
          toast("Nuovo token creato: inseriscilo nel Shield");
        }, { kind: "danger" })))),

    card("Password del pannello", "Cambiandola, gli altri browser collegati devono rientrare.", null,
      h("form", { class: "form", onsubmit: (e) => e.preventDefault() }, cur, nw, nw2,
        h("div", {}, actionBtn("Cambia password", async () => {
          if (nw.value !== nw2.value) throw new Error("Le due password nuove non coincidono");
          await api("/api/admin/password", { method: "POST", body: { current: cur.value, new: nw.value } });
          cur.value = nw.value = nw2.value = "";
          toast("Password cambiata");
        }, { kind: "primary" })))),

    card("Informazioni", null, null, h("dl", { class: "kv" },
      h("dt", {}, "Versione"), h("dd", {}, s.version),
      h("dt", {}, "Volume NAS"), h("dd", {}, `${s.browse_root} (sola lettura)`),
      // Required by TMDB's API terms of use.
      h("dt", {}, "Metadati"), h("dd", {}, "Titoli, trame e immagini da ",
        h("a", { href: "https://www.themoviedb.org/", target: "_blank", rel: "noopener" }, "TMDB"),
        ". Questo prodotto usa l'API di TMDB ma non è approvato né certificato da TMDB."))));
}
