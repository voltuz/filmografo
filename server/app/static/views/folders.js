// Cartelle: library folders (Film / Serie TV), with a folder picker over the NAS volume.
import { api, h, clear, card, pageHead, btn, actionBtn, icon, modal, confirmDialog, toast, toastError, size, plural }
  from "../ui.js";

const KIND = { movies: "Film", shows: "Serie TV" };

export function render(main) {
  const list = h("div", { class: "stack" }, h("div", { class: "empty" }, h("span", { class: "spin" })));
  let root = "/volume1";
  main.append(
    pageHead("Cartelle", "Le cartelle del NAS che Filmografo tiene d'occhio. Il server le legge soltanto: non modifica mai i tuoi file.",
      btn("Aggiungi cartella", () => pickFolder(root, refresh), { kind: "primary", iconName: "add" })),
    list);
  const refresh = async () => {
    try {
      const r = await api("/api/admin/libraries");
      root = r.browse_root;
      draw(list, r.libraries, refresh);
    } catch (e) { toastError(e); }
  };
  refresh();
}

function health(lib) {
  if (!lib.enabled) return h("span", { class: "chip" }, "Disattivata");
  if (!lib.exists) return h("span", { class: "chip bad" }, "Non trovata");
  if (!lib.healthy) return h("span", { class: "chip warn" }, "Vuota o non leggibile");
  return h("span", { class: "chip ok" }, "OK");
}

function draw(el, libs, refresh) {
  if (!libs.length) {
    clear(el, card(null, null, null, h("p", { class: "empty" },
      "Nessuna cartella. Aggiungi la cartella dei film e quella delle serie TV per iniziare.")));
    return;
  }
  clear(el, libs.map((lib) => {
    const toggle = h("input", { type: "checkbox", checked: lib.enabled, onchange: async () => {
      try {
        await api(`/api/admin/libraries/${lib.id}`, { method: "PATCH", body: { enabled: toggle.checked } });
        toast(toggle.checked ? "Cartella attivata: i suoi titoli tornano visibili" : "Cartella disattivata: i suoi titoli vengono nascosti");
        refresh();
      } catch (e) { toastError(e); toggle.checked = !toggle.checked; }
    } });
    const kind = h("select", { style: { width: "auto" }, onchange: async () => {
      const ok = await confirmDialog("Cambiare tipo?",
        `Tutti i file di questa cartella verranno riabbinati come ${KIND[kind.value]}. Può volerci qualche minuto.`);
      if (!ok) { kind.value = lib.kind; return; }
      try {
        await api(`/api/admin/libraries/${lib.id}`, { method: "PATCH", body: { kind: kind.value } });
        toast("Tipo cambiato: riabbinamento in corso");
        refresh();
      } catch (e) { toastError(e); kind.value = lib.kind; }
    } }, Object.entries(KIND).map(([k, label]) => h("option", { value: k, selected: k === lib.kind }, label)));
    return card(null, null, null,
      h("div", { class: "row", style: { alignItems: "flex-start" } },
        h("div", { style: { color: "var(--accent)", marginTop: "2px" } }, icon("folder")),
        h("div", { class: "grow", style: { flex: 1, minWidth: 0 } },
          h("div", { class: "row" }, h("h3", { style: { overflowWrap: "anywhere" } }, lib.path), health(lib)),
          h("div", { class: "muted small", style: { marginTop: "4px" } },
            `${plural(lib.files, "file", "file")} · ${size(lib.size)}`,
            lib.missing ? ` · ${plural(lib.missing, "file mancante", "file mancanti")}` : "")),
        h("label", { class: "switch", title: "Attiva / disattiva" }, toggle, h("span"))),
      h("div", { class: "row", style: { marginTop: "16px" } },
        h("span", { class: "muted small" }, "Contiene"), kind,
        h("span", { class: "spacer" }),
        actionBtn("Scansiona", async () => {
          await api("/api/admin/scan", { method: "POST", body: { library_id: lib.id } });
          toast("Scansione della cartella avviata");
        }, { small: true, iconName: "scan", disabled: !lib.enabled }),
        btn("Rimuovi", async () => {
          const ok = await confirmDialog("Rimuovere la cartella?",
            `${lib.path} non verrà più letta e i suoi titoli spariranno dalla libreria. I file sul NAS non vengono toccati; ` +
            "se la aggiungi di nuovo, progressi e liste tornano.", { ok: "Rimuovi", danger: true });
          if (!ok) return;
          try { await api(`/api/admin/libraries/${lib.id}`, { method: "DELETE" }); toast("Cartella rimossa"); refresh(); }
          catch (e) { toastError(e); }
        }, { small: true, kind: "danger", iconName: "del" })));
  }));
}

/** Folder picker over /volume1: browse, then add the current folder as Film or Serie TV. */
function pickFolder(root, done) {
  const body = h("div", { class: "browser" }, h("div", { class: "empty" }, h("span", { class: "spin" })));
  let current = null;
  let kind = "movies";
  const seg = h("div", { class: "seg" }, Object.entries(KIND).map(([k, label]) =>
    h("button", { type: "button", class: k === kind ? "on" : "", onclick: (e) => {
      kind = k;
      for (const b of seg.children) b.classList.toggle("on", b === e.currentTarget);
    } }, label)));

  const go = async (path) => {
    try {
      const r = await api(`/api/admin/browse${path ? `?path=${encodeURIComponent(path)}` : ""}`);
      current = r;
      clear(body,
        h("div", { class: "crumbs" },
          h("a", { onclick: () => go(r.root) }, r.root),
          r.crumbs.map((c) => [h("span", { class: "faint" }, "/"), h("a", { onclick: () => go(c.path) }, c.name)])),
        r.library ? h("p", { class: "small", style: { margin: 0, color: "var(--warn)" } },
          `Questa cartella è già nella libreria (${KIND[r.library.kind]}).`) : null,
        h("div", { class: "dirs" },
          r.parent ? h("div", { class: "dir", onclick: () => go(r.parent) }, icon("up"), h("span", { class: "grow" }, "..")) : null,
          r.dirs.length ? r.dirs.map((d) => h("div", { class: "dir", onclick: () => go(d.path), title: d.path },
            icon("folder"), h("span", { class: "grow" }, d.name),
            d.videos ? h("span", { class: "chip" }, plural(d.videos, "video", "video")) : null))
            : h("div", { class: "empty small" }, "Nessuna sottocartella")),
        h("div", { class: "muted small" }, r.videos
          ? `${plural(r.videos, "video", "video")} direttamente in questa cartella`
          : "Le sottocartelle vengono lette tutte: per i film va bene una cartella per film."));
    } catch (e) { toastError(e); }
  };

  modal({
    title: "Aggiungi una cartella",
    body: h("div", { class: "stack" }, body, h("div", { class: "row" }, h("strong", {}, "Contiene:"), seg)),
    actions: [
      ["Annulla", () => {}, { kind: "ghost" }],
      ["Usa questa cartella", async () => {
        if (!current) return false;
        try {
          await api("/api/admin/libraries", { method: "POST", body: { path: current.path, kind } });
          toast("Cartella aggiunta: scansione avviata");
          done();
        } catch (e) { toastError(e); return false; }
      }, { kind: "primary", async: true }],
    ],
  });
  go(root);
}
