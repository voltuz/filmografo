// Contenuti extra: the folders of bonus content, the film each one belongs to, and every clip (rename, hide).
import { api, h, clear, card, pageHead, btn, actionBtn, modal, toast, toastError, size, clock, poster, plural, t }
  from "../ui.js";

export function render(main, rest, params) {
  const itemId = params.get("item");
  let filter = params.get("filter") === "unassigned" ? "unassigned" : "all";
  const body = h("div", { class: "stack" }, h("div", { class: "empty" }, h("span", { class: "spin" })));
  const seg = h("div", { class: "seg" }, [["all", t("library.filterAll")], ["unassigned", t("extras.unassignedPl")]].map(
    ([k, label]) => h("button", { type: "button", class: k === filter ? "on" : "", "data-k": k, onclick: () => {
      filter = k;
      for (const b of seg.children) b.classList.toggle("on", b.dataset.k === k);
      history.replaceState(history.state, "", `#/extra${k === "unassigned" ? "?filter=unassigned" : ""}`);
      load();
    } }, label)));

  const load = async () => {
    try {
      const q = itemId ? `?item_id=${itemId}` : filter === "unassigned" ? "?unassigned=true" : "";
      draw(body, await api(`/api/admin/extras${q}`), load, !!itemId);
    } catch (e) { toastError(e); }
  };
  main.append(
    pageHead(t("nav.extras"), t("extras.subtitle"),
      itemId ? btn(t("extras.all"), () => (location.hash = "#/extra"), { kind: "ghost", iconName: "back" }) : seg),
    body);
  load();
}

function draw(el, r, reload, forItem) {
  if (!r.folders) {
    clear(el, card(null, null, null, h("p", { class: "empty" }, t("extras.noFolder"),
      " ", h("a", { href: "#/cartelle" }, t("nav.folders")))));
    return;
  }
  if (!r.groups.length) {
    clear(el, card(null, null, null, h("p", { class: "empty" }, forItem ? t("extras.noneForFilm") : t("extras.none"))));
    return;
  }
  clear(el, r.groups.map((g) => groupCard(g, reload)));
}

function groupCard(g, reload) {
  const film = g.film
    ? h("div", { class: "row", style: { gap: "10px" } },
      poster(g.film.poster, g.film.title),
      h("a", { href: `#/libreria/${g.film.id}`, style: { fontWeight: 800 } }, g.film.title),
      g.film.year ? h("span", { class: "faint" }, g.film.year) : null,
      g.manual ? h("span", { class: "chip accent", title: t("extras.manualTip") }, t("library.manualMatch")) : null)
    : h("span", { class: "chip warn" }, t("extras.unassigned"));
  const hiddenN = g.clips.filter((c) => c.hidden).length;
  return card(g.name,
    plural(g.clips.length, "count.extra") + (hiddenN ? ` · ${t("extras.hiddenN", { n: hiddenN })}` : ""),
    [
      btn(t("extras.changeFilm"), () => pickFilm(g, reload), { small: true, kind: "primary", iconName: "link" }),
      g.manual ? actionBtn(t("extras.automatic"), async () => {
        const res = await api("/api/admin/extras/assign", { method: "PUT", body: { path: g.path, item_id: null } });
        toast(res.item_id ? t("extras.autoMatched") : t("extras.autoNone"));
        reload();
      }, { small: true, kind: "ghost" }) : null,
    ],
    h("div", { style: { marginBottom: "12px" } }, film),
    clipsTable(g));
}

function clipsTable(g) {
  const rows = [];
  let section = null;
  const multi = new Set(g.clips.map((c) => c.section)).size > 1;
  for (const c of g.clips) {
    if (multi && c.section !== section) {
      section = c.section;
      rows.push(h("tr", {}, h("td", { colspan: 5, class: "faint small", style: { fontWeight: 800, paddingTop: "14px" } },
        section || t("extras.mainFolder"))));
    }
    rows.push(clipRow(c));
  }
  return h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, [t("col.title"), t("library.duration"), t("extras.quality"), t("extras.size"), t("extras.visible")]
      .map((label) => h("th", {}, label)))),
    h("tbody", {}, rows)));
}

function clipRow(c) {
  const input = h("input", { value: c.title || "", placeholder: c.auto_title, title: c.name, onchange: async () => {
    try {
      const r = await api(`/api/admin/extras/${c.id}`, { method: "PATCH", body: { title: input.value } });
      c.title = input.value.trim() || null;
      toast(t("extras.saved", { title: r.display_title }));
    } catch (e) { toastError(e); }
  } });
  const row = h("tr", { style: { opacity: c.hidden ? 0.5 : 1 } });
  const visible = h("input", { type: "checkbox", checked: !c.hidden, onchange: async () => {
    try {
      await api(`/api/admin/extras/${c.id}`, { method: "PATCH", body: { hidden: !visible.checked } });
      c.hidden = !visible.checked;
      row.style.opacity = c.hidden ? 0.5 : 1;
      toast(c.hidden ? t("extras.hiddenToast") : t("extras.shownToast"));
    } catch (e) { toastError(e); visible.checked = !visible.checked; }
  } });
  return clear(row,
    h("td", { style: { minWidth: "280px" } }, input, h("div", { class: "faint small", style: { marginTop: "3px" } }, c.name)),
    h("td", { style: { whiteSpace: "nowrap" } }, c.duration_ms ? clock(c.duration_ms) : "—",
      c.watched ? h("span", { class: "chip ok", style: { marginLeft: "6px" } }, t("common.watched")) : null),
    h("td", {}, c.quality || "—"),
    h("td", { style: { whiteSpace: "nowrap" } }, size(c.size)),
    h("td", {}, h("label", { class: "switch", title: t("extras.visibleTip") }, visible, h("span"))));
}

/** Choose the film a folder belongs to, among the library's films. */
function pickFilm(g, reload) {
  const q = h("input", { type: "search", placeholder: t("library.moviePlaceholder"), value: g.film ? "" : g.name.split("/").pop() });
  const results = h("div", { class: "results" });
  let dialog, timer, seq = 0;
  const search = async () => {
    const my = ++seq;
    try {
      const r = await api(`/api/admin/items?type=movie&q=${encodeURIComponent(q.value.trim())}&limit=24`);
      if (my !== seq) return;
      clear(results, r.items.length ? r.items.map((m) => h("div", { class: "result", onclick: () => choose(m) },
        m.poster ? h("img", { src: m.poster, alt: "", loading: "lazy" }) : h("div", { class: "ph" }, m.title),
        h("div", { class: "t" }, m.title), h("div", { class: "y" }, m.year || ""),
        g.film?.id === m.id ? h("span", { class: "chip ok" }, t("library.current")) : null))
        : h("p", { class: "empty" }, t("extras.noFilms")));
    } catch (e) { clear(results, h("p", { class: "empty" }, e.message)); }
  };
  const choose = async (m) => {
    try {
      await api("/api/admin/extras/assign", { method: "PUT", body: { path: g.path, item_id: m.id } });
      toast(t("extras.assigned", { title: m.title }));
      dialog.close();
      reload();
    } catch (e) { toastError(e); }
  };
  q.addEventListener("input", () => { clearTimeout(timer); timer = setTimeout(search, 250); });
  dialog = modal({
    title: t("extras.pickTitle", { name: g.name }),
    body: h("div", { class: "stack" }, q, results),
    actions: [[t("common.cancel"), () => {}, { kind: "ghost" }]],
  });
  search();
}
