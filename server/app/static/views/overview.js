// Panoramica: what's playing, library numbers, scans, disk space, recent activity.
import { api, h, clear, card, pageHead, actionBtn, every, num, size, ago, until, clock, plural, poster, phaseLabel, toast, t }
  from "../ui.js";

export function render(main) {
  const body = h("div", { class: "stack" }, h("div", { class: "empty" }, h("span", { class: "spin" })));
  main.append(pageHead(t("nav.overview"), t("overview.subtitle")), body);
  return every(5000, async () => draw(body, await api("/api/admin/overview")));
}

function draw(el, o) {
  const c = o.counts;
  const stat = (n, label, href, warn) => h("div", { class: ["stat", href && "link", warn && "warn"],
    onclick: href ? () => (location.hash = href) : null }, h("div", { class: "n" }, n), h("div", { class: "l" }, label));
  clear(el,
    o.now_playing.length ? card(t("overview.nowPlaying"), null, null, h("div", { class: "list" }, o.now_playing.map((p) =>
      h("div", { class: "playing" },
        p.image ? h("img", { src: p.image, alt: "" }) : h("div", { class: "ph", style: { aspectRatio: "16/9" } }),
        h("div", {},
          h("div", { class: "row" }, h("span", { class: "dot live" }), h("strong", {}, p.title)),
          h("div", { class: "bar", style: { margin: "12px 0 6px" } },
            h("div", { style: { width: `${p.duration_ms ? (100 * p.position_ms) / p.duration_ms : 0}%` } })),
          h("div", { class: "muted small" }, t("overview.positionOf", { pos: clock(p.position_ms), dur: clock(p.duration_ms) }))))))) : null,

    h("div", { class: "grid stats" },
      stat(num(c.movies), t("type.movies"), "#/libreria?type=movie"),
      stat(num(c.shows), t("type.shows"), "#/libreria?type=show"),
      stat(num(c.episodes), t("type.episodes"), "#/libreria?type=episode"),
      stat(size(c.size), plural(c.files, "count.file")),
      stat(num(c.unmatched), t("status.unmatchedPl"), "#/libreria?filter=unmatched", c.unmatched > 0),
      stat(num(c.missing_files), t("status.missingFiles"), "#/libreria?filter=missing", c.missing_files > 0)),

    h("div", { class: "grid two" }, scanCard(o), systemCard(o)),

    o.recently_added.length ? card(t("overview.recentlyAdded"), null, null, h("div", { class: "posters" },
      o.recently_added.map((it) => h("a", { class: "poster", href: `#/libreria/${it.show_id || it.id}` },
        poster(it.poster, it.title, ""), h("div", { class: "t" }, it.show_title || it.title),
        h("div", { class: "y" }, it.episode ? `S${it.season}E${it.episode}` : it.year || ""))))) : null,

    o.recently_watched.length ? card(t("overview.recentlyWatched"), null, null, h("div", { class: "list" }, o.recently_watched.map((w) =>
      h("a", { class: "item", href: `#/libreria/${w.id}`, style: { color: "inherit", textDecoration: "none" } },
        poster(w.poster, w.title),
        h("div", { class: "grow" }, h("div", { class: "title" }, w.title),
          h("div", { class: "sub" }, w.watched ? t("common.watched") : t("overview.stoppedAt", { pos: clock(w.position_ms), dur: clock(w.duration_ms) }))),
        h("span", { class: "faint small" }, ago(w.updated_at)))))) : null);
}

function scanCard(o) {
  const s = o.scan, last = o.last_scan;
  const pct = s.files_total ? Math.round((100 * s.files_seen) / s.files_total) : 0;
  return card(t("overview.scan"), s.running ? null : (s.next_at ? t("scan.nextAuto", { when: until(s.next_at) }) : t("overview.autoOff")),
    actionBtn(s.running ? t("overview.running") : t("overview.scanNow"), async () => {
      await api("/api/admin/scan", { method: "POST", body: { full: false } });
      toast(t("scan.started"));
    }, { kind: "primary", small: true, disabled: s.running }),
    s.running
      ? h("div", {},
        h("div", { class: "row" }, h("span", { class: "dot live" }), h("strong", {}, phaseLabel(s.phase)),
          h("span", { class: "spacer" }), h("span", { class: "muted small" }, `${num(s.files_seen)} / ${num(s.files_total)}`)),
        h("div", { class: "bar", style: { marginTop: "10px" } }, h("div", { style: { width: `${pct}%` } })))
      : last
        ? h("dl", { class: "kv" },
          h("dt", {}, t("overview.last")), h("dd", {}, `${ago(last.finished_at)} · ${plural(last.files_seen, "count.file")}`),
          h("dt", {}, t("overview.news")), h("dd", {}, news(last)),
          last.errors.length ? [h("dt", {}, t("overview.errors")), h("dd", {}, h("a", { href: "#/scansioni" }, plural(last.errors.length, "count.error")))] : null)
        : h("p", { class: "muted" }, t("overview.noScans")));
}

export function news(s) {
  const parts = [];
  if (s.new_movies) parts.push(plural(s.new_movies, "count.movie"));
  if (s.new_shows) parts.push(plural(s.new_shows, "count.show"));
  if (s.new_episodes) parts.push(plural(s.new_episodes, "count.episode"));
  return parts.length ? parts.join(" · ") : t("overview.noNews");
}

function systemCard(o) {
  const d = o.disk;
  return card(t("overview.system"), t("overview.systemSub", { version: o.version, ago: ago(o.started_at) }), null,
    d ? h("div", { style: { marginBottom: "14px" } },
      h("div", { class: "row small" }, h("strong", {}, t("overview.diskSpace", { path: d.path })), h("span", { class: "spacer" }),
        h("span", { class: "muted" }, t("overview.diskFree", { free: size(d.free), total: size(d.total) }))),
      h("div", { class: "bar", style: { marginTop: "8px" } }, h("div", { style: { width: `${(100 * d.used) / d.total}%` } }))) : null,
    h("dl", { class: "kv" },
      h("dt", {}, t("nav.folders")), h("dd", {}, h("a", { href: "#/cartelle" }, plural(o.libraries, "count.folder"))),
      h("dt", {}, "TMDB"), h("dd", {}, o.tmdb ? t("overview.tmdbOk") : h("a", { href: "#/impostazioni" }, t("overview.tmdbMissing"))),
      h("dt", {}, "Database"), h("dd", {}, size(o.storage.database)),
      h("dt", {}, t("overview.images")), h("dd", {}, size(o.storage.images)),
      h("dt", {}, t("nav.lists")), h("dd", {}, h("a", { href: "#/liste" }, num(o.counts.lists)))));
}
