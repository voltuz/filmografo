// Liste: the lists made on the Shield (create, rename, delete, remove titles).
import { api, h, clear, card, pageHead, btn, actionBtn, modal, confirmDialog, toast, toastError, plural, poster, t } from "../ui.js";

const WATCHLIST = 1;

export function render(main) {
  const body = h("div", { class: "stack" }, h("div", { class: "empty" }, h("span", { class: "spin" })));
  const refresh = async () => {
    try { draw(body, await api("/api/lists"), refresh); } catch (e) { toastError(e); }
  };
  main.append(pageHead(t("nav.lists"), t("lists.subtitle"),
    btn(t("lists.new"), () => nameDialog(t("lists.new"), "", async (name) => {
      await api("/api/lists", { method: "POST", body: { name } });
      toast(t("lists.created"));
      refresh();
    }), { kind: "primary", iconName: "add" })), body);
  refresh();
}

function nameDialog(title, value, save) {
  const input = h("input", { type: "text", value, placeholder: t("lists.namePlaceholder"), maxlength: 80 });
  modal({
    title, narrow: true, body: h("form", { onsubmit: (e) => { e.preventDefault(); e.target.closest(".modal").querySelector(".btn.primary").click(); } }, input),
    actions: [[t("common.cancel"), () => {}, { kind: "ghost" }], [t("common.save"), async () => {
      const name = input.value.trim();
      if (!name) { toastError(new Error(t("lists.nameRequired"))); return false; }
      try { await save(name); } catch (e) { toastError(e); return false; }
    }, { kind: "primary", async: true }]],
  });
}

function draw(el, lists, refresh) {
  clear(el, lists.map((l) => {
    const items = h("div", { class: "posters", style: { display: "none" } });
    let open = false;
    const toggle = btn(l.count ? t("lists.showTitles") : t("lists.empty"), async () => {
      open = !open;
      items.style.display = open ? "" : "none";
      toggle.lastChild.textContent = open ? t("lists.hideTitles") : t("lists.showTitles");
      if (open) await loadItems(l, items, refresh);
    }, { small: true, disabled: !l.count });
    return card(l.name, plural(l.count, "count.title"), [
      toggle,
      btn(t("lists.rename"), () => nameDialog(t("lists.renameTitle"), l.name, async (name) => {
        await api(`/api/lists/${l.id}`, { method: "PATCH", body: { name } });
        toast(t("lists.renamed"));
        refresh();
      }), { small: true, iconName: "edit" }),
      l.id === WATCHLIST ? null : btn(t("common.delete"), async () => {
        if (!await confirmDialog(t("lists.deleteTitle", { name: l.name }), t("lists.deleteText"),
          { ok: t("common.delete"), danger: true })) return;
        try { await api(`/api/lists/${l.id}`, { method: "DELETE" }); toast(t("lists.deleted")); refresh(); } catch (e) { toastError(e); }
      }, { small: true, kind: "danger", iconName: "del" }),
    ], items);
  }));
}

async function loadItems(l, el, refresh) {
  clear(el, h("div", { class: "empty" }, h("span", { class: "spin" })));
  try {
    const cards = await api(`/api/lists/${l.id}`);
    clear(el, cards.map((c) => h("div", { class: "poster" },
      h("a", { href: `#/libreria/${c.id}` }, poster(c.poster, c.title, "")),
      h("div", { class: "t" }, c.title),
      h("div", { class: "row", style: { justifyContent: "space-between" } },
        h("span", { class: "y" }, c.year || ""),
        actionBtn("", async () => {
          await api(`/api/lists/${l.id}/items/${c.id}`, { method: "DELETE" });
          toast(t("lists.itemRemoved", { title: c.title }));
          refresh();
        }, { small: true, kind: "ghost", iconName: "del", title: t("lists.removeItem") })))));
  } catch (e) { toastError(e); }
}
