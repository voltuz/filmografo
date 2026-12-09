// Panoramica: what's playing, library numbers, scans, disk space, recent activity.
import { api, h, clear, card, pageHead, actionBtn, every, num, size, ago, until, clock, plural, poster, phaseLabel, toast }
  from "../ui.js";

export function render(main) {
  const body = h("div", { class: "stack" }, h("div", { class: "empty" }, h("span", { class: "spin" })));
  main.append(pageHead("Panoramica", "Lo stato del server Filmografo sul NAS"), body);
  return every(5000, async () => draw(body, await api("/api/admin/overview")));
}

function draw(el, o) {
  const c = o.counts;
  const stat = (n, label, href, warn) => h("div", { class: ["stat", href && "link", warn && "warn"],
    onclick: href ? () => (location.hash = href) : null }, h("div", { class: "n" }, n), h("div", { class: "l" }, label));
  clear(el,
    o.now_playing.length ? card("In riproduzione", null, null, h("div", { class: "list" }, o.now_playing.map((p) =>
      h("div", { class: "playing" },
        p.image ? h("img", { src: p.image, alt: "" }) : h("div", { class: "ph", style: { aspectRatio: "16/9" } }),
        h("div", {},
          h("div", { class: "row" }, h("span", { class: "dot live" }), h("strong", {}, p.title)),
          h("div", { class: "bar", style: { margin: "12px 0 6px" } },
            h("div", { style: { width: `${p.duration_ms ? (100 * p.position_ms) / p.duration_ms : 0}%` } })),
          h("div", { class: "muted small" }, `${clock(p.position_ms)} di ${clock(p.duration_ms)}`)))))) : null,

    h("div", { class: "grid stats" },
      stat(num(c.movies), "Film", "#/libreria?type=movie"),
      stat(num(c.shows), "Serie", "#/libreria?type=show"),
      stat(num(c.episodes), "Episodi", "#/libreria?type=episode"),
      stat(size(c.size), plural(c.files, "file", "file")),
      stat(num(c.unmatched), "Non riconosciuti", "#/libreria?filter=unmatched", c.unmatched > 0),
      stat(num(c.missing_files), "File mancanti", "#/libreria?filter=missing", c.missing_files > 0)),

    h("div", { class: "grid two" }, scanCard(o), systemCard(o)),

    o.recently_added.length ? card("Aggiunti di recente", null, null, h("div", { class: "posters" },
      o.recently_added.map((it) => h("a", { class: "poster", href: `#/libreria/${it.show_id || it.id}` },
        poster(it.poster, it.title, ""), h("div", { class: "t" }, it.show_title || it.title),
        h("div", { class: "y" }, it.episode ? `S${it.season}E${it.episode}` : it.year || ""))))) : null,

    o.recently_watched.length ? card("Visti di recente", null, null, h("div", { class: "list" }, o.recently_watched.map((w) =>
      h("a", { class: "item", href: `#/libreria/${w.id}`, style: { color: "inherit", textDecoration: "none" } },
        poster(w.poster, w.title),
        h("div", { class: "grow" }, h("div", { class: "title" }, w.title),
          h("div", { class: "sub" }, w.watched ? "Visto" : `Fermo a ${clock(w.position_ms)} di ${clock(w.duration_ms)}`)),
        h("span", { class: "faint small" }, ago(w.updated_at)))))) : null);
}

function scanCard(o) {
  const s = o.scan, last = o.last_scan;
  const pct = s.files_total ? Math.round((100 * s.files_seen) / s.files_total) : 0;
  return card("Scansione", s.running ? null : (s.next_at ? `Prossima automatica ${until(s.next_at)}` : "Automatica disattivata"),
    actionBtn(s.running ? "In corso…" : "Scansiona ora", async () => {
      await api("/api/admin/scan", { method: "POST", body: { full: false } });
      toast("Scansione avviata");
    }, { kind: "primary", small: true, disabled: s.running }),
    s.running
      ? h("div", {},
        h("div", { class: "row" }, h("span", { class: "dot live" }), h("strong", {}, phaseLabel(s.phase)),
          h("span", { class: "spacer" }), h("span", { class: "muted small" }, `${num(s.files_seen)} / ${num(s.files_total)}`)),
        h("div", { class: "bar", style: { marginTop: "10px" } }, h("div", { style: { width: `${pct}%` } })))
      : last
        ? h("dl", { class: "kv" },
          h("dt", {}, "Ultima"), h("dd", {}, `${ago(last.finished_at)} · ${plural(last.files_seen, "file", "file")}`),
          h("dt", {}, "Novità"), h("dd", {}, news(last)),
          last.errors.length ? [h("dt", {}, "Errori"), h("dd", {}, h("a", { href: "#/scansioni" }, plural(last.errors.length, "errore", "errori")))] : null)
        : h("p", { class: "muted" }, "Nessuna scansione registrata."));
}

export function news(s) {
  const parts = [];
  if (s.new_movies) parts.push(plural(s.new_movies, "film", "film"));
  if (s.new_shows) parts.push(plural(s.new_shows, "serie", "serie"));
  if (s.new_episodes) parts.push(plural(s.new_episodes, "episodio", "episodi"));
  return parts.length ? parts.join(" · ") : "nessun nuovo titolo";
}

function systemCard(o) {
  const d = o.disk;
  return card("Sistema", `Filmografo ${o.version} · avviato ${ago(o.started_at)}`, null,
    d ? h("div", { style: { marginBottom: "14px" } },
      h("div", { class: "row small" }, h("strong", {}, `Spazio su ${d.path}`), h("span", { class: "spacer" }),
        h("span", { class: "muted" }, `${size(d.free)} liberi di ${size(d.total)}`)),
      h("div", { class: "bar", style: { marginTop: "8px" } }, h("div", { style: { width: `${(100 * d.used) / d.total}%` } }))) : null,
    h("dl", { class: "kv" },
      h("dt", {}, "Cartelle"), h("dd", {}, h("a", { href: "#/cartelle" }, plural(o.libraries, "cartella", "cartelle"))),
      h("dt", {}, "TMDB"), h("dd", {}, o.tmdb ? "collegato" : h("a", { href: "#/impostazioni" }, "token mancante")),
      h("dt", {}, "Database"), h("dd", {}, size(o.storage.database)),
      h("dt", {}, "Immagini"), h("dd", {}, size(o.storage.images)),
      h("dt", {}, "Liste"), h("dd", {}, h("a", { href: "#/liste" }, num(o.counts.lists)))));
}
