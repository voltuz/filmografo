// Libreria: every title with filters; detail page with files, tracks and fixes (match, metadata, progress).
import { api, h, clear, card, pageHead, btn, actionBtn, modal, confirmDialog, toast, toastError, num, size, plural,
  dateTime, clock, poster, icon } from "../ui.js";

const TYPES = [["titles", "Film e serie"], ["movie", "Film"], ["show", "Serie"], ["episode", "Episodi"]];
const FILTERS = [["all", "Tutti"], ["unmatched", "Non riconosciuti"], ["missing", "File mancanti"]];
const TYPE_LABEL = { movie: "Film", show: "Serie", episode: "Episodio" };
const PAGE = 60;

export function render(main, rest, params) {
  if (rest[0]) return detail(main, Number(rest[0]));
  let type = params.get("type") || "titles", filter = params.get("filter") || "all", q = params.get("q") || "";
  let offset = 0, seq = 0;
  const table = h("tbody");
  const more = h("div", { class: "row", style: { justifyContent: "center", marginTop: "14px" } });
  const count = h("span", { class: "muted small" });

  const seg = (opts, get, set) => {
    const el = h("div", { class: "seg" }, opts.map(([k, label]) => h("button", {
      type: "button", class: k === get() ? "on" : "",
      onclick: () => { set(k); for (const b of el.children) b.classList.toggle("on", b.dataset.k === k); load(true); },
      "data-k": k }, label)));
    return el;
  };
  let timer;
  const search = h("input", { type: "search", placeholder: "Cerca per titolo o nome del file…", value: q,
    style: { maxWidth: "380px" }, oninput: () => { clearTimeout(timer); timer = setTimeout(() => { q = search.value; load(true); }, 250); } });

  async function load(reset) {
    if (reset) { offset = 0; clear(table); }
    const my = ++seq;
    const url = `/api/admin/items?type=${type}&filter=${filter}&q=${encodeURIComponent(q)}&offset=${offset}&limit=${PAGE}`;
    history.replaceState(null, "", `#/libreria?type=${type}&filter=${filter}${q ? `&q=${encodeURIComponent(q)}` : ""}`);
    try {
      const r = await api(url);
      if (my !== seq) return;
      count.textContent = plural(r.total, "titolo", "titoli");
      if (!r.items.length && !offset) table.append(h("tr", {}, h("td", { colspan: 5, class: "empty" }, "Nessun titolo.")));
      for (const it of r.items) table.append(row(it));
      offset += r.items.length;
      clear(more, offset < r.total ? btn(`Mostra altri (${num(r.total - offset)})`, () => load(false)) : null);
    } catch (e) { toastError(e); }
  }

  main.append(
    pageHead("Libreria", "Tutti i titoli trovati nelle cartelle. Apri un titolo per vederne i file o correggerne l'abbinamento."),
    card(null, null, null,
      h("div", { class: "row", style: { marginBottom: "16px" } },
        search, seg(TYPES, () => type, (v) => { type = v; }), seg(FILTERS, () => filter, (v) => { filter = v; }),
        h("span", { class: "spacer" }), count),
      h("div", { class: "table-wrap" }, h("table", {},
        h("thead", {}, h("tr", {}, ["", "Titolo", "Tipo", "File", "Stato"].map((t) => h("th", {}, t)))), table)),
      more));
  load(true);
}

function row(it) {
  const title = it.type === "episode"
    ? `${it.show_title || "?"} · S${String(it.season ?? 0).padStart(2, "0")}E${String(it.episode ?? 0).padStart(2, "0")}`
    : it.title;
  return h("tr", { class: "click", onclick: () => (location.hash = `#/libreria/${it.id}`) },
    h("td", { style: { width: "56px" } }, poster(it.poster, it.title)),
    h("td", {}, h("div", { style: { fontWeight: 800 } }, title),
      h("div", { class: "faint small" }, it.type === "episode" ? it.title : it.year || "")),
    h("td", {}, TYPE_LABEL[it.type]),
    h("td", {}, it.type === "show" ? plural(it.episodes, "episodio", "episodi") : num(it.files)),
    h("td", {}, h("div", { class: "row", style: { gap: "6px" } },
      it.tmdb_id || it.type === "episode" ? null : h("span", { class: "chip warn" }, "Non riconosciuto"),
      it.has_missing ? h("span", { class: "chip bad" }, "File mancanti") : null,
      it.tmdb_id || it.type === "episode" ? (!it.has_missing ? h("span", { class: "chip ok" }, "OK") : null) : null)));
}

// ---------------------------------------------------------------- detail
function detail(main, id) {
  const body = h("div", {}, h("div", { class: "empty" }, h("span", { class: "spin" })));
  main.append(body);
  const reload = async () => {
    try { draw(body, await api(`/api/admin/items/${id}`), reload); } catch (e) {
      clear(body, pageHead("Titolo non trovato", e.message, btn("Torna alla libreria", () => (location.hash = "#/libreria"))));
    }
  };
  reload();
}

function draw(el, d, reload) {
  const isEp = d.type === "episode";
  const heading = isEp ? `${d.show_title} · S${d.season}E${d.episode}` : d.title;
  const missing = d.files_all.filter((f) => f.missing).length;
  const tmdbUrl = d.tmdb_id && !isEp ? `https://www.themoviedb.org/${d.type === "show" ? "tv" : "movie"}/${d.tmdb_id}` : null;
  const watched = d.type === "show" ? d.watched : !!d.watched;

  clear(el,
    h("div", { class: "row", style: { marginBottom: "18px" } },
      btn("Libreria", () => history.length > 1 ? history.back() : (location.hash = "#/libreria"), { kind: "ghost", small: true, iconName: "back" }),
      isEp && d.parent_id ? btn(d.show_title, () => (location.hash = `#/libreria/${d.parent_id}`), { kind: "ghost", small: true }) : null),
    h("div", { class: "detail-head" },
      poster(d.poster, d.title, ""),
      h("div", {},
        h("h1", {}, heading),
        isEp ? h("div", { class: "muted", style: { marginTop: "4px" } }, d.title) : null,
        d.original_title && d.original_title !== d.title ? h("div", { class: "muted", style: { fontStyle: "italic" } }, d.original_title) : null,
        h("div", { class: "meta" },
          h("span", { class: "chip" }, TYPE_LABEL[d.type]),
          d.year ? h("span", { class: "chip" }, d.year) : null,
          d.tmdb_id ? h("span", { class: "chip ok" }, `TMDB ${d.tmdb_id}`) : (!isEp ? h("span", { class: "chip warn" }, "Non riconosciuto") : null),
          watched ? h("span", { class: "chip ok" }, "Visto") : null,
          d.resume?.position_ms ? h("span", { class: "chip accent" }, `Fermo a ${clock(d.resume.position_ms)}`) : null,
          missing ? h("span", { class: "chip bad" }, plural(missing, "file mancante", "file mancanti")) : null,
          d.overrides.length ? h("span", { class: "chip accent", title: "Abbinamento fissato a mano" }, "Abbinamento manuale") : null),
        d.overview ? h("p", { class: "overview" }, d.overview) : null,
        h("dl", { class: "kv", style: { margin: "14px 0" } },
          d.genres?.length ? [h("dt", {}, "Generi"), h("dd", {}, d.genres.join(", "))] : null,
          d.directors?.length ? [h("dt", {}, d.type === "movie" ? "Regia" : "Creata da"), h("dd", {}, d.directors.join(", "))] : null,
          d.collection ? [h("dt", {}, "Saga"), h("dd", {}, d.collection)] : null,
          d.lists.length ? [h("dt", {}, "Liste"), h("dd", {}, d.lists.map((l) => l.name).join(", "))] : null,
          [h("dt", {}, "Aggiunto"), h("dd", {}, dateTime(d.added_at))],
          tmdbUrl ? [h("dt", {}, "TMDB"), h("dd", {}, h("a", { href: tmdbUrl, target: "_blank", rel: "noopener" }, "Apri su themoviedb.org"))] : null),
        h("div", { class: "row" },
          btn(isEp ? "Correggi abbinamento della serie" : "Correggi abbinamento", () => fixMatch(d), { kind: "primary", iconName: "link" }),
          actionBtn("Aggiorna metadati", async () => {
            const r = await api(`/api/admin/items/${d.id}/refresh`, { method: "POST" });
            toast(`Metadati aggiornati (${plural(r.refreshed, "file", "file")})`);
            reload();
          }, { iconName: "scan" }),
          actionBtn(watched ? "Segna come non visto" : "Segna come visto", async () => {
            await api(`/api/watched/${d.id}`, { method: "POST", body: { watched: !watched } });
            reload();
          }),
          d.resume ? actionBtn("Azzera progresso", async () => {
            if (!await confirmDialog("Azzerare il progresso?", "Il titolo ripartirà dall'inizio e non sarà più segnato come visto.")) return;
            await api(`/api/admin/items/${d.id}/progress/reset`, { method: "POST" });
            toast("Progresso azzerato");
            reload();
          }, { kind: "ghost" }) : null,
          missing ? actionBtn("Rimuovi file mancanti", async () => {
            if (!await confirmDialog("Rimuovere i file mancanti?",
              "I file che non esistono più vengono dimenticati. Se il titolo resta senza file, sparisce con il suo progresso.",
              { ok: "Rimuovi", danger: true })) return;
            const r = await api(`/api/admin/files/cleanup?item_id=${d.id}`, { method: "POST" });
            toast(`${plural(r.files, "file rimosso", "file rimossi")}`);
            if (r.items) location.hash = "#/libreria"; else reload();
          }, { kind: "danger" }) : null))),

    d.episodes.length ? card("Episodi", plural(d.episodes.length, "episodio", "episodi"), null, episodesTable(d.episodes)) : null,
    d.files_all.length ? card("File", null, null, h("div", { class: "list" }, d.files_all.map(fileBox))) : null);
}

function episodesTable(eps) {
  return h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, ["Ep.", "Titolo", "File", ""].map((t) => h("th", {}, t)))),
    h("tbody", {}, eps.map((e) => h("tr", { class: "click", onclick: () => (location.hash = `#/libreria/${e.id}`) },
      h("td", { style: { whiteSpace: "nowrap" } }, `S${String(e.season).padStart(2, "0")}E${String(e.episode).padStart(2, "0")}`),
      h("td", {}, e.title),
      h("td", {}, num(e.files), e.missing_files ? h("span", { class: "chip bad", style: { marginLeft: "6px" } }, `${e.missing_files} mancanti`) : null),
      h("td", {}, e.watched ? h("span", { class: "chip ok" }, "Visto") : null))))));
}

function fileBox(f) {
  const i = f.info || {}, v = i.video || {};
  const audio = (i.audio || []).map((a) => `${a.label || a.codec}${a.lang ? ` (${a.lang})` : ""}${a.commentary ? " · commento" : ""}`);
  const subs = (i.subs || []).map((s) => `${s.lang || "?"}${s.forced ? " forzati" : ""}${s.codec ? ` · ${s.codec}` : ""}`);
  return h("div", { class: ["file", f.missing && "missing"] },
    h("div", { class: "row" },
      h("strong", {}, f.label || f.path.split(/[\\/]/).pop()),
      f.missing ? h("span", { class: "chip bad" }, "Mancante") : null,
      h("span", { class: "spacer" }), h("span", { class: "muted small" }, size(f.size))),
    h("div", { class: "path" }, f.path),
    h("dl", { class: "kv" },
      v.codec ? [h("dt", {}, "Video"), h("dd", {}, [v.codec?.toUpperCase(), v.width && `${v.width}×${v.height}`,
        v.bit_depth && `${v.bit_depth}-bit`, (v.hdr || []).join(" ") || "SDR", v.fps && `${Number(v.fps).toFixed(3)} fps`,
        v.dv && `Dolby Vision P${v.dv.profile}`].filter(Boolean).join(" · "))] : null,
      audio.length ? [h("dt", {}, "Audio"), h("dd", {}, audio.join(" · "))] : null,
      subs.length ? [h("dt", {}, "Sottotitoli"), h("dd", {}, subs.join(" · "))] : null,
      f.subs.length ? [h("dt", {}, "Esterni"), h("dd", {}, f.subs.map((s) =>
        `${s.lang || "?"}${s.forced ? " forzati" : ""} (${s.codec})`).join(" · "))] : null,
      i.duration_ms ? [h("dt", {}, "Durata"), h("dd", {}, clock(i.duration_ms))] : null,
      i.bitrate ? [h("dt", {}, "Bitrate"), h("dd", {}, `${Math.round(i.bitrate / 1e6)} Mb/s`)] : null,
      [h("dt", {}, "Aggiunto"), h("dd", {}, dateTime(f.added_at))]));
}

/** Search TMDB and pin the title (or the episode's series) to the chosen result. */
function fixMatch(d) {
  const kind = d.type === "movie" ? "movie" : "show";
  const startTitle = d.type === "episode" ? d.show_title : (d.original_title || d.title);
  const q = h("input", { type: "search", value: startTitle || "", placeholder: kind === "movie" ? "Titolo del film" : "Titolo della serie" });
  const year = h("input", { type: "number", value: d.type === "movie" && d.year ? d.year : "", placeholder: "Anno", style: { width: "110px" } });
  const results = h("div", { class: "results" });
  let dialog;
  const search = async () => {
    clear(results, h("div", { class: "empty" }, h("span", { class: "spin" })));
    try {
      const rows = await api(`/api/admin/tmdb/search?kind=${kind}&q=${encodeURIComponent(q.value)}${year.value ? `&year=${year.value}` : ""}`);
      clear(results, rows.length ? rows.map((r) => h("div", { class: "result", title: r.overview || "", onclick: () => choose(r) },
        r.poster ? h("img", { src: r.poster, alt: "", loading: "lazy" }) : h("div", { class: "ph" }, r.title),
        h("div", { class: "t" }, r.title), h("div", { class: "y" }, [r.year, r.original_title !== r.title ? r.original_title : null].filter(Boolean).join(" · ")),
        r.id === d.tmdb_id ? h("span", { class: "chip ok" }, "attuale") : null))
        : h("p", { class: "empty" }, "Nessun risultato. Prova il titolo originale o togli l'anno."));
    } catch (e) { clear(results, h("p", { class: "empty" }, e.message)); }
  };
  const choose = async (r) => {
    if (!await confirmDialog(`Abbinare a “${r.title}”${r.year ? ` (${r.year})` : ""}?`,
      d.type === "movie" ? "Tutti i file di questo film verranno abbinati al risultato scelto. La scelta resta anche dopo le prossime scansioni."
        : "Tutti gli episodi di questa serie verranno abbinati al risultato scelto. La scelta resta anche dopo le prossime scansioni.")) return;
    try {
      const res = await api(`/api/admin/items/${d.id}/match`, { method: "POST", body: { tmdb_id: r.id } });
      toast("Abbinamento corretto");
      dialog.close();
      location.hash = `#/libreria/${res.item_id}`;
      if (String(res.item_id) === String(d.id) || res.item_id === d.parent_id) window.dispatchEvent(new HashChangeEvent("hashchange"));
    } catch (e) { toastError(e); }
  };
  dialog = modal({
    title: kind === "movie" ? "Correggi abbinamento" : "Correggi abbinamento della serie",
    body: h("div", { class: "stack" },
      h("form", { class: "row", onsubmit: (e) => { e.preventDefault(); search(); } },
        h("div", { style: { flex: 1 } }, q), year, h("button", { class: "btn primary", type: "submit" }, "Cerca")),
      results),
    actions: [["Chiudi", () => {}, { kind: "ghost" }]],
  });
  if (q.value) search();
}
