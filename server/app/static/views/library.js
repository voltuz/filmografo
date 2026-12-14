// Libreria: every title with filters; detail page with files, tracks and fixes (match, metadata, progress).
import { api, h, clear, card, pageHead, btn, actionBtn, modal, confirmDialog, toast, toastError, num, size, plural,
  dateTime, clock, poster, icon, t } from "../ui.js";

// Labels are looked up when drawn, so a language change shows up on the next render.
const TYPES = () => [["titles", t("type.titles")], ["movie", t("type.movies")], ["show", t("type.shows")], ["episode", t("type.episodes")]];
const FILTERS = () => [["all", t("library.filterAll")], ["unmatched", t("status.unmatchedPl")], ["missing", t("status.missingFiles")]];
const typeLabel = (type) => (["movie", "show", "episode"].includes(type) ? t(`type.${type}`) : undefined);
const PAGE = 60;

export function render(main, rest, params) {
  if (rest[0]) return detail(main, Number(rest[0]));
  let type = params.get("type") || "titles", filter = params.get("filter") || "all", q = params.get("q") || "";
  let offset = 0, seq = 0;
  const table = h("tbody");
  const more = h("div", { class: "row", style: { justifyContent: "center", marginTop: "14px" } });
  const count = h("span", { class: "muted small" });
  // Back from a title: load as many rows as were showing (history.state.rows), so app.js can scroll back to it.
  const shown = history.state?.rows || 0;

  const seg = (opts, get, set) => {
    const el = h("div", { class: "seg" }, opts.map(([k, label]) => h("button", {
      type: "button", class: k === get() ? "on" : "",
      onclick: () => { set(k); for (const b of el.children) b.classList.toggle("on", b.dataset.k === k); load(true); },
      "data-k": k }, label)));
    return el;
  };
  let timer;
  const search = h("input", { type: "search", placeholder: t("library.search"), value: q,
    style: { maxWidth: "380px" }, oninput: () => { clearTimeout(timer); timer = setTimeout(() => { q = search.value; load(true); }, 250); } });

  async function load(reset, upTo = 0) {
    if (reset) { offset = 0; clear(table); }
    const my = ++seq;
    history.replaceState(history.state, "", `#/libreria?type=${type}&filter=${filter}${q ? `&q=${encodeURIComponent(q)}` : ""}`);
    try {
      let r;
      do {
        const limit = Math.min(500, Math.max(PAGE, upTo - offset));
        r = await api(`/api/admin/items?type=${type}&filter=${filter}&q=${encodeURIComponent(q)}&offset=${offset}&limit=${limit}`);
        if (my !== seq) return;
        count.textContent = plural(r.total, "count.title");
        if (!r.items.length && !offset) table.append(h("tr", {}, h("td", { colspan: 5, class: "empty" }, t("library.none"))));
        for (const it of r.items) table.append(row(it));
        offset += r.items.length;
      } while (r.items.length && offset < upTo && offset < r.total);
      history.replaceState({ ...history.state, rows: offset }, "");
      clear(more, offset < r.total ? btn(t("library.more", { n: num(r.total - offset) }), () => load(false)) : null);
    } catch (e) { toastError(e); }
  }

  main.append(
    pageHead(t("nav.library"), t("library.subtitle")),
    card(null, null, null,
      h("div", { class: "row", style: { marginBottom: "16px" } },
        search, seg(TYPES(), () => type, (v) => { type = v; }), seg(FILTERS(), () => filter, (v) => { filter = v; }),
        h("span", { class: "spacer" }), count),
      h("div", { class: "table-wrap" }, h("table", {},
        h("thead", {}, h("tr", {}, ["", t("col.title"), t("col.type"), t("col.files"), t("col.status")].map((label) => h("th", {}, label)))), table)),
      more));
  load(true, shown);
}

function row(it) {
  const title = it.type === "episode"
    ? `${it.show_title || "?"} · S${String(it.season ?? 0).padStart(2, "0")}E${String(it.episode ?? 0).padStart(2, "0")}`
    : it.title;
  return h("tr", { class: "click", onclick: () => (location.hash = `#/libreria/${it.id}`) },
    h("td", { style: { width: "56px" } }, poster(it.poster, it.title)),
    h("td", {}, h("div", { style: { fontWeight: 800 } }, title),
      h("div", { class: "faint small" }, it.type === "episode" ? it.title : it.year || "")),
    h("td", {}, typeLabel(it.type)),
    h("td", {}, it.type === "show" ? plural(it.episodes, "count.episode") : num(it.files)),
    h("td", {}, h("div", { class: "row", style: { gap: "6px" } },
      it.tmdb_id || it.type === "episode" ? null : h("span", { class: "chip warn" }, t("status.unmatched")),
      it.has_missing ? h("span", { class: "chip bad" }, t("status.missingFiles")) : null,
      it.tmdb_id || it.type === "episode" ? (!it.has_missing ? h("span", { class: "chip ok" }, t("status.ok")) : null) : null)));
}

// ---------------------------------------------------------------- detail
function detail(main, id) {
  const body = h("div", {}, h("div", { class: "empty" }, h("span", { class: "spin" })));
  main.append(body);
  const reload = async () => {
    try { draw(body, await api(`/api/admin/items/${id}`), reload); } catch (e) {
      clear(body, pageHead(t("library.notFound"), e.message, btn(t("library.back"), () => (location.hash = "#/libreria"))));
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
      btn(t("nav.library"), () => history.length > 1 ? history.back() : (location.hash = "#/libreria"), { kind: "ghost", small: true, iconName: "back" }),
      isEp && d.parent_id ? btn(d.show_title, () => (location.hash = `#/libreria/${d.parent_id}`), { kind: "ghost", small: true }) : null),
    h("div", { class: "detail-head" },
      poster(d.poster, d.title, ""),
      h("div", {},
        h("h1", {}, heading),
        isEp ? h("div", { class: "muted", style: { marginTop: "4px" } }, d.title) : null,
        d.original_title && d.original_title !== d.title ? h("div", { class: "muted", style: { fontStyle: "italic" } }, d.original_title) : null,
        h("div", { class: "meta" },
          h("span", { class: "chip" }, typeLabel(d.type)),
          d.year ? h("span", { class: "chip" }, d.year) : null,
          d.tmdb_id ? h("span", { class: "chip ok" }, `TMDB ${d.tmdb_id}`) : (!isEp ? h("span", { class: "chip warn" }, t("status.unmatched")) : null),
          watched ? h("span", { class: "chip ok" }, t("common.watched")) : null,
          d.resume?.position_ms ? h("span", { class: "chip accent" }, t("library.stoppedAt", { pos: clock(d.resume.position_ms) })) : null,
          missing ? h("span", { class: "chip bad" }, plural(missing, "count.fileMissing")) : null,
          d.overrides.length ? h("span", { class: "chip accent", title: t("library.manualMatchTip") }, t("library.manualMatch")) : null),
        d.overview ? h("p", { class: "overview" }, d.overview) : null,
        h("dl", { class: "kv", style: { margin: "14px 0" } },
          d.genres?.length ? [h("dt", {}, t("library.genres")), h("dd", {}, d.genres.join(", "))] : null,
          d.directors?.length ? [h("dt", {}, d.type === "movie" ? t("library.directedBy") : t("library.createdBy")), h("dd", {}, d.directors.join(", "))] : null,
          d.collection ? [h("dt", {}, t("library.collection")), h("dd", {}, d.collection)] : null,
          d.lists.length ? [h("dt", {}, t("nav.lists")), h("dd", {}, d.lists.map((l) => l.name).join(", "))] : null,
          d.extras_count ? [h("dt", {}, t("extras.forFilm")),
            h("dd", {}, h("a", { href: `#/extra?item=${d.id}` }, t("extras.openForFilm", { n: plural(d.extras_count, "count.extra") })))] : null,
          [h("dt", {}, t("library.added")), h("dd", {}, dateTime(d.added_at))],
          tmdbUrl ? [h("dt", {}, "TMDB"), h("dd", {}, h("a", { href: tmdbUrl, target: "_blank", rel: "noopener" }, t("library.openTmdb")))] : null),
        h("div", { class: "row" },
          btn(isEp ? t("library.fixShowMatch") : t("library.fixMatch"), () => fixMatch(d), { kind: "primary", iconName: "link" }),
          actionBtn(t("library.refresh"), async () => {
            const r = await api(`/api/admin/items/${d.id}/refresh`, { method: "POST" });
            toast(t("library.refreshed", { files: plural(r.refreshed, "count.file") }));
            reload();
          }, { iconName: "scan" }),
          actionBtn(watched ? t("library.markUnwatched") : t("library.markWatched"), async () => {
            await api(`/api/watched/${d.id}`, { method: "POST", body: { watched: !watched } });
            reload();
          }),
          d.resume ? actionBtn(t("library.resetProgress"), async () => {
            if (!await confirmDialog(t("library.resetTitle"), t("library.resetText"))) return;
            await api(`/api/admin/items/${d.id}/progress/reset`, { method: "POST" });
            toast(t("library.progressReset"));
            reload();
          }, { kind: "ghost" }) : null,
          missing ? actionBtn(t("library.removeMissing"), async () => {
            if (!await confirmDialog(t("library.removeMissingTitle"), t("library.removeMissingText"),
              { ok: t("common.remove"), danger: true })) return;
            const r = await api(`/api/admin/files/cleanup?item_id=${d.id}`, { method: "POST" });
            toast(plural(r.files, "count.fileRemoved"));
            if (r.items) location.hash = "#/libreria"; else reload();
          }, { kind: "danger" }) : null))),

    d.episodes.length ? card(t("type.episodes"), plural(d.episodes.length, "count.episode"), null, episodesTable(d.episodes)) : null,
    d.files_all.length ? card(t("library.files"), null, null, h("div", { class: "list" }, d.files_all.map((f) => fileBox(f, reload)))) : null);
}

function episodesTable(eps) {
  return h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, [t("col.episode"), t("col.title"), t("col.files"), ""].map((label) => h("th", {}, label)))),
    h("tbody", {}, eps.map((e) => h("tr", { class: "click", onclick: () => (location.hash = `#/libreria/${e.id}`) },
      h("td", { style: { whiteSpace: "nowrap" } }, `S${String(e.season).padStart(2, "0")}E${String(e.episode).padStart(2, "0")}`),
      h("td", {}, e.title),
      h("td", {}, num(e.files), e.missing_files ? h("span", { class: "chip bad", style: { marginLeft: "6px" } }, t("library.missingN", { n: e.missing_files })) : null),
      h("td", {}, e.watched ? h("span", { class: "chip ok" }, t("common.watched")) : null))))));
}

function fileBox(f, reload) {
  const i = f.info || {}, v = i.video || {};
  const audio = (i.audio || []).map((a) => `${a.label || a.codec}${a.lang ? ` (${a.lang})` : ""}${a.commentary ? ` · ${t("library.commentary")}` : ""}`);
  const subs = (i.subs || []).map((s) => `${s.lang || "?"}${s.forced ? ` ${t("library.forced")}` : ""}${s.codec ? ` · ${s.codec}` : ""}`);
  return h("div", { class: ["file", f.missing && "missing"] },
    h("div", { class: "row" },
      h("strong", {}, f.label || f.path.split(/[\\/]/).pop()),
      f.missing ? h("span", { class: "chip bad" }, t("library.missing")) : null,
      h("span", { class: "spacer" }), h("span", { class: "muted small" }, size(f.size))),
    h("div", { class: "path" }, f.path),
    h("dl", { class: "kv" },
      v.codec ? [h("dt", {}, "Video"), h("dd", {}, [v.codec?.toUpperCase(), v.width && `${v.width}×${v.height}`,
        v.bit_depth && `${v.bit_depth}-bit`, (v.hdr || []).join(" ") || "SDR", v.fps && `${Number(v.fps).toFixed(3)} fps`,
        v.dv && `Dolby Vision P${v.dv.profile}`].filter(Boolean).join(" · "))] : null,
      audio.length ? [h("dt", {}, "Audio"), h("dd", {}, audio.join(" · "))] : null,
      subs.length ? [h("dt", {}, t("library.subtitles")), h("dd", {}, subs.join(" · "))] : null,
      [h("dt", {}, t("library.external")), h("dd", {}, externalSubs(f, reload))],
      i.duration_ms ? [h("dt", {}, t("library.duration")), h("dd", {}, clock(i.duration_ms))] : null,
      i.bitrate ? [h("dt", {}, "Bitrate"), h("dd", {}, `${Math.round(i.bitrate / 1e6)} Mb/s`)] : null,
      [h("dt", {}, t("library.added")), h("dd", {}, dateTime(f.added_at))]));
}

// ---------------------------------------------------------------- external subtitles
// ISO 639-2, as the server stores them (the same codes sidecar file names give).
const SUB_LANGS = [["ita", "Italiano"], ["eng", "English"], ["fre", "Français"], ["ger", "Deutsch"], ["spa", "Español"],
  ["por", "Português"], ["dut", "Nederlands"], ["jpn", "日本語"]];
const langName = (code) => SUB_LANGS.find(([k]) => k === code)?.[1] || code || "?";
const langSelect = (value, extra = []) => h("select", {}, [...extra, ...SUB_LANGS].map(([k, label]) =>
  h("option", { value: k, selected: k === value }, label)));
const PROVIDER_NAMES = { opensubtitles: "OpenSubtitles", subdl: "SubDL" };

function sourceChip(s) {
  if (s.source === "download") return h("span", { class: "chip accent" }, PROVIDER_NAMES[s.provider] || s.provider || t("subs.downloaded"));
  if (s.source === "upload") return h("span", { class: "chip accent" }, t("subs.uploaded"));
  return h("span", { class: "chip" }, t("subs.onNas"));
}

/** The subtitle files outside the video: the NAS's (read-only), downloaded and uploaded ones. */
function externalSubs(f, reload) {
  return h("div", { style: { display: "flex", flexDirection: "column", gap: "4px", alignItems: "flex-start" } },
    f.subs.map((s) => h("div", { class: "row", style: { gap: "8px" } },
      h("span", {}, `${langName(s.lang)}${s.forced ? ` ${t("library.forced")}` : ""}${s.sdh ? " SDH" : ""} (${s.codec})`),
      sourceChip(s),
      s.label && s.source !== "sidecar" ? h("span", { class: "faint small", style: { overflowWrap: "anywhere" } }, s.label) : null,
      s.source !== "sidecar" ? btn("", async () => {
        if (!await confirmDialog(t("subs.deleteTitle"), t("subs.deleteText"), { ok: t("common.remove"), danger: true })) return;
        try { await api(`/api/admin/subs/${s.id}`, { method: "DELETE" }); toast(t("subs.deleted")); reload(); } catch (e) { toastError(e); }
      }, { small: true, iconName: "del", title: t("common.remove"), kind: "ghost" }) : null)),
    f.missing ? null : h("div", { class: "row", style: { gap: "8px" } },
      btn(t("subs.search"), () => searchSubs(f, reload), { small: true, iconName: "download" }),
      btn(t("subs.upload"), () => uploadSub(f, reload), { small: true, iconName: "add" })));
}

/** Search OpenSubtitles / SubDL for this file and download the chosen result. */
function searchSubs(f, reload) {
  const langs = langSelect("auto", [["auto", t("subs.langAuto")]]);
  const q = h("input", { type: "search", placeholder: t("subs.queryPlaceholder") });
  const results = h("div", {});
  const search = async () => {
    clear(results, h("div", { class: "empty" }, h("span", { class: "spin" })));
    try {
      const params = new URLSearchParams();
      if (langs.value !== "auto") params.set("langs", langs.value);
      if (q.value.trim()) params.set("q", q.value.trim());
      const r = await api(`/api/files/${f.id}/subs/search?${params}`);
      clear(results,
        r.errors.map((e) => h("p", { class: "small", style: { color: "var(--bad)", margin: "0 0 8px" } }, e.message)),
        r.results.length ? h("div", { class: "table-wrap" }, h("table", {},
          h("thead", {}, h("tr", {}, [t("subs.colLang"), t("subs.colRelease"), t("subs.colSource"), t("subs.colDownloads"), ""].map((x) => h("th", {}, x)))),
          h("tbody", {}, r.results.map((x) => h("tr", {},
            h("td", { style: { whiteSpace: "nowrap" } }, langName(x.lang)),
            h("td", {}, h("div", { style: { overflowWrap: "anywhere" } }, x.name || "—"),
              h("div", { class: "row", style: { gap: "4px", marginTop: "4px" } },
                x.hash_match ? h("span", { class: "chip ok", title: t("subs.syncedTip") }, t("subs.synced")) : null,
                x.sdh ? h("span", { class: "chip" }, "SDH") : null,
                x.forced ? h("span", { class: "chip" }, t("library.forced")) : null,
                x.ai ? h("span", { class: "chip warn" }, t("subs.ai")) : null)),
            h("td", {}, x.provider_name),
            h("td", {}, x.downloads ? num(x.downloads) : "—"),
            h("td", {}, actionBtn(t("subs.download"), async () => {
              const res = await api(`/api/files/${f.id}/subs/download`, { method: "POST",
                body: { provider: x.provider, ref: x.ref, lang: x.lang, forced: x.forced, sdh: x.sdh, label: x.name } });
              toast(res.remaining != null ? t("subs.downloadedLeft", { n: res.remaining }) : t("subs.downloadedOk"));
              dialog.close();
              reload();
            }, { small: true, kind: "primary" })))))))
          : h("p", { class: "empty" }, t("library.noResults")));
    } catch (e) { clear(results, h("p", { class: "empty" }, e.message)); }
  };
  const dialog = modal({
    title: t("subs.searchTitle"),
    body: h("div", { class: "stack" },
      h("div", { class: "faint small", style: { overflowWrap: "anywhere" } }, f.path.split(/[\\/]/).pop()),
      h("form", { class: "row", onsubmit: (e) => { e.preventDefault(); search(); } },
        langs, h("div", { style: { flex: 1 } }, q), h("button", { class: "btn primary", type: "submit" }, t("library.searchBtn"))),
      results),
    actions: [[t("common.close"), () => {}, { kind: "ghost" }]],
  });
  search();
}

/** Guess the language from a name like "Film.ita.forced.srt". */
function guessLang(name) {
  const tokens = name.toLowerCase().split(/[.\s_\-\[\]()]+/);
  const alias = { it: "ita", ita: "ita", italian: "ita", en: "eng", eng: "eng", english: "eng", fr: "fre", fre: "fre",
    fra: "fre", de: "ger", ger: "ger", deu: "ger", es: "spa", spa: "spa", pt: "por", por: "por", nl: "dut", dut: "dut", ja: "jpn", jpn: "jpn" };
  return tokens.map((x) => alias[x]).find(Boolean) || "ita";
}

/** Attach a subtitle file of your own to this video (kept on the server: the NAS folders are read-only). */
function uploadSub(f, reload) {
  const file = h("input", { type: "file", accept: ".srt,.ass,.ssa,.vtt,.sup" });
  let lang = langSelect("ita");
  const langBox = h("div", {}, lang);
  const forced = h("input", { type: "checkbox" });
  const sdh = h("input", { type: "checkbox" });
  file.onchange = () => {
    const name = file.files[0]?.name || "";
    lang = langSelect(guessLang(name));
    clear(langBox, lang);
    forced.checked = /(^|[.\s_-])forced([.\s_-]|$)/i.test(name);
    sdh.checked = /(^|[.\s_-])(sdh|cc|hi)([.\s_-]|$)/i.test(name);
  };
  modal({
    title: t("subs.uploadTitle"), narrow: true,
    body: h("div", { class: "form" },
      h("label", { class: "field" }, t("subs.file"), h("small", {}, t("subs.fileHelp")), file),
      h("label", { class: "field" }, t("subs.colLang"), langBox),
      h("label", { class: "row", style: { gap: "8px" } }, forced, t("subs.forcedLabel")),
      h("label", { class: "row", style: { gap: "8px" } }, sdh, t("subs.sdhLabel"))),
    actions: [[t("common.cancel"), () => {}, { kind: "ghost" }], [t("subs.uploadBtn"), async () => {
      const chosen = file.files[0];
      if (!chosen) { toastError(new Error(t("subs.chooseFirst"))); return false; }
      const params = new URLSearchParams({ name: chosen.name, lang: lang.value, forced: forced.checked, sdh: sdh.checked });
      try {
        await api(`/api/admin/files/${f.id}/subs?${params}`, { method: "PUT", body: chosen });
      } catch (e) { toastError(e); return false; }
      toast(t("subs.uploaded"));
      reload();
    }, { kind: "primary", async: true }]],
  });
}

/** Search TMDB and pin the title (or the episode's series) to the chosen result. */
function fixMatch(d) {
  const kind = d.type === "movie" ? "movie" : "show";
  const startTitle = d.type === "episode" ? d.show_title : (d.original_title || d.title);
  const q = h("input", { type: "search", value: startTitle || "", placeholder: kind === "movie" ? t("library.moviePlaceholder") : t("library.showPlaceholder") });
  const year = h("input", { type: "number", value: d.type === "movie" && d.year ? d.year : "", placeholder: t("library.year"), style: { width: "110px" } });
  const results = h("div", { class: "results" });
  let dialog;
  const search = async () => {
    clear(results, h("div", { class: "empty" }, h("span", { class: "spin" })));
    try {
      const rows = await api(`/api/admin/tmdb/search?kind=${kind}&q=${encodeURIComponent(q.value)}${year.value ? `&year=${year.value}` : ""}`);
      clear(results, rows.length ? rows.map((r) => h("div", { class: "result", title: r.overview || "", onclick: () => choose(r) },
        r.poster ? h("img", { src: r.poster, alt: "", loading: "lazy" }) : h("div", { class: "ph" }, r.title),
        h("div", { class: "t" }, r.title), h("div", { class: "y" }, [r.year, r.original_title !== r.title ? r.original_title : null].filter(Boolean).join(" · ")),
        r.id === d.tmdb_id ? h("span", { class: "chip ok" }, t("library.current")) : null))
        : h("p", { class: "empty" }, t("library.noResults")));
    } catch (e) { clear(results, h("p", { class: "empty" }, e.message)); }
  };
  const choose = async (r) => {
    if (!await confirmDialog(t("library.matchTitle", { title: r.title, year: r.year ? ` (${r.year})` : "" }),
      d.type === "movie" ? t("library.matchMovieText") : t("library.matchShowText"))) return;
    try {
      const res = await api(`/api/admin/items/${d.id}/match`, { method: "POST", body: { tmdb_id: r.id } });
      toast(t("library.matched"));
      dialog.close();
      location.hash = `#/libreria/${res.item_id}`;
      if (String(res.item_id) === String(d.id) || res.item_id === d.parent_id) window.dispatchEvent(new HashChangeEvent("hashchange"));
    } catch (e) { toastError(e); }
  };
  dialog = modal({
    title: kind === "movie" ? t("library.fixMatch") : t("library.fixShowMatch"),
    body: h("div", { class: "stack" },
      h("form", { class: "row", onsubmit: (e) => { e.preventDefault(); search(); } },
        h("div", { style: { flex: 1 } }, q), year, h("button", { class: "btn primary", type: "submit" }, t("library.searchBtn"))),
      results),
    actions: [[t("common.close"), () => {}, { kind: "ghost" }]],
  });
  if (q.value) search();
}
