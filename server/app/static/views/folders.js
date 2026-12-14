// Cartelle: library folders (Film / Serie TV), with a folder picker over the NAS volume.
import { api, h, clear, card, pageHead, btn, actionBtn, icon, modal, confirmDialog, toast, toastError, size, plural, t }
  from "../ui.js";

const KINDS = ["movies", "shows", "extras"];
const kindLabel = (k) => t(`kind.${k}`);

export function render(main) {
  const list = h("div", { class: "stack" }, h("div", { class: "empty" }, h("span", { class: "spin" })));
  let root = "/volume1";
  main.append(
    pageHead(t("nav.folders"), t("folders.subtitle"),
      btn(t("folders.add"), () => pickFolder(root, refresh), { kind: "primary", iconName: "add" })),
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
  if (!lib.enabled) return h("span", { class: "chip" }, t("folders.disabled"));
  if (!lib.exists) return h("span", { class: "chip bad" }, t("folders.notFound"));
  if (!lib.healthy) return h("span", { class: "chip warn" }, t("folders.unreadable"));
  return h("span", { class: "chip ok" }, t("status.ok"));
}

function draw(el, libs, refresh) {
  if (!libs.length) {
    clear(el, card(null, null, null, h("p", { class: "empty" }, t("folders.none"))));
    return;
  }
  clear(el, libs.map((lib) => {
    const toggle = h("input", { type: "checkbox", checked: lib.enabled, onchange: async () => {
      try {
        await api(`/api/admin/libraries/${lib.id}`, { method: "PATCH", body: { enabled: toggle.checked } });
        toast(toggle.checked ? t("folders.enabledToast") : t("folders.disabledToast"));
        refresh();
      } catch (e) { toastError(e); toggle.checked = !toggle.checked; }
    } });
    const kind = h("select", { style: { width: "auto" }, onchange: async () => {
      const ok = await confirmDialog(t("folders.kindTitle"), t("folders.kindText", { kind: kindLabel(kind.value) }));
      if (!ok) { kind.value = lib.kind; return; }
      try {
        await api(`/api/admin/libraries/${lib.id}`, { method: "PATCH", body: { kind: kind.value } });
        toast(t("folders.kindChanged"));
        refresh();
      } catch (e) { toastError(e); kind.value = lib.kind; }
    } }, KINDS.map((k) => h("option", { value: k, selected: k === lib.kind }, kindLabel(k))));
    return card(null, null, null,
      h("div", { class: "row", style: { alignItems: "flex-start" } },
        h("div", { style: { color: "var(--accent)", marginTop: "2px" } }, icon("folder")),
        h("div", { class: "grow", style: { flex: 1, minWidth: 0 } },
          h("div", { class: "row" }, h("h3", { style: { overflowWrap: "anywhere" } }, lib.path), health(lib)),
          h("div", { class: "muted small", style: { marginTop: "4px" } },
            `${plural(lib.files, "count.file")} · ${size(lib.size)}`,
            lib.missing ? ` · ${plural(lib.missing, "count.fileMissing")}` : "")),
        h("label", { class: "switch", title: t("folders.toggle") }, toggle, h("span"))),
      h("div", { class: "row", style: { marginTop: "16px" } },
        h("span", { class: "muted small" }, t("folders.contains")), kind,
        h("span", { class: "spacer" }),
        actionBtn(t("folders.scan"), async () => {
          await api("/api/admin/scan", { method: "POST", body: { library_id: lib.id } });
          toast(t("folders.scanStarted"));
        }, { small: true, iconName: "scan", disabled: !lib.enabled }),
        btn(t("common.remove"), async () => {
          const ok = await confirmDialog(t("folders.removeTitle"), t("folders.removeText", { path: lib.path }),
            { ok: t("common.remove"), danger: true });
          if (!ok) return;
          try { await api(`/api/admin/libraries/${lib.id}`, { method: "DELETE" }); toast(t("folders.removed")); refresh(); }
          catch (e) { toastError(e); }
        }, { small: true, kind: "danger", iconName: "del" })));
  }));
}

/** Folder picker over /volume1: browse, then add the current folder as Film or Serie TV. */
function pickFolder(root, done) {
  const body = h("div", { class: "browser" }, h("div", { class: "empty" }, h("span", { class: "spin" })));
  let current = null;
  let kind = "movies";
  const seg = h("div", { class: "seg" }, KINDS.map((k) =>
    h("button", { type: "button", class: k === kind ? "on" : "", onclick: (e) => {
      kind = k;
      for (const b of seg.children) b.classList.toggle("on", b === e.currentTarget);
    } }, kindLabel(k))));

  const go = async (path) => {
    try {
      const r = await api(`/api/admin/browse${path ? `?path=${encodeURIComponent(path)}` : ""}`);
      current = r;
      clear(body,
        h("div", { class: "crumbs" },
          h("a", { onclick: () => go(r.root) }, r.root),
          r.crumbs.map((c) => [h("span", { class: "faint" }, "/"), h("a", { onclick: () => go(c.path) }, c.name)])),
        r.library ? h("p", { class: "small", style: { margin: 0, color: "var(--warn)" } },
          t("folders.inLibrary", { kind: kindLabel(r.library.kind) })) : null,
        h("div", { class: "dirs" },
          r.parent ? h("div", { class: "dir", onclick: () => go(r.parent) }, icon("up"), h("span", { class: "grow" }, "..")) : null,
          r.dirs.length ? r.dirs.map((d) => h("div", { class: "dir", onclick: () => go(d.path), title: d.path },
            icon("folder"), h("span", { class: "grow" }, d.name),
            d.videos ? h("span", { class: "chip" }, plural(d.videos, "count.video")) : null))
            : h("div", { class: "empty small" }, t("folders.noSubfolders"))),
        h("div", { class: "muted small" }, r.videos
          ? t("folders.videosHere", { videos: plural(r.videos, "count.video") })
          : t("folders.subfoldersHint")));
    } catch (e) { toastError(e); }
  };

  modal({
    title: t("folders.addTitle"),
    body: h("div", { class: "stack" }, body, h("div", { class: "row" }, h("strong", {}, t("folders.containsColon")), seg)),
    actions: [
      [t("common.cancel"), () => {}, { kind: "ghost" }],
      [t("folders.use"), async () => {
        if (!current) return false;
        try {
          await api("/api/admin/libraries", { method: "POST", body: { path: current.path, kind } });
          toast(t("folders.added"));
          done();
        } catch (e) { toastError(e); return false; }
      }, { kind: "primary", async: true }],
    ],
  });
  go(root);
}
