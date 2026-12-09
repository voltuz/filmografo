// Liste: the lists made on the Shield (create, rename, delete, remove titles).
import { api, h, clear, card, pageHead, btn, actionBtn, modal, confirmDialog, toast, toastError, plural, poster } from "../ui.js";

const WATCHLIST = 1;

export function render(main) {
  const body = h("div", { class: "stack" }, h("div", { class: "empty" }, h("span", { class: "spin" })));
  const refresh = async () => {
    try { draw(body, await api("/api/lists"), refresh); } catch (e) { toastError(e); }
  };
  main.append(pageHead("Liste", "Le liste che vedi nella scheda Liste del Shield.",
    btn("Nuova lista", () => nameDialog("Nuova lista", "", async (name) => {
      await api("/api/lists", { method: "POST", body: { name } });
      toast("Lista creata");
      refresh();
    }), { kind: "primary", iconName: "add" })), body);
  refresh();
}

function nameDialog(title, value, save) {
  const input = h("input", { type: "text", value, placeholder: "Nome della lista", maxlength: 80 });
  modal({
    title, narrow: true, body: h("form", { onsubmit: (e) => { e.preventDefault(); e.target.closest(".modal").querySelector(".btn.primary").click(); } }, input),
    actions: [["Annulla", () => {}, { kind: "ghost" }], ["Salva", async () => {
      const name = input.value.trim();
      if (!name) { toastError(new Error("Scrivi un nome")); return false; }
      try { await save(name); } catch (e) { toastError(e); return false; }
    }, { kind: "primary", async: true }]],
  });
}

function draw(el, lists, refresh) {
  clear(el, lists.map((l) => {
    const items = h("div", { class: "posters", style: { display: "none" } });
    let open = false;
    const toggle = btn(l.count ? "Mostra titoli" : "Vuota", async () => {
      open = !open;
      items.style.display = open ? "" : "none";
      toggle.lastChild.textContent = open ? "Nascondi titoli" : "Mostra titoli";
      if (open) await loadItems(l, items, refresh);
    }, { small: true, disabled: !l.count });
    return card(l.name, plural(l.count, "titolo", "titoli"), [
      toggle,
      btn("Rinomina", () => nameDialog("Rinomina lista", l.name, async (name) => {
        await api(`/api/lists/${l.id}`, { method: "PATCH", body: { name } });
        toast("Lista rinominata");
        refresh();
      }), { small: true, iconName: "edit" }),
      l.id === WATCHLIST ? null : btn("Elimina", async () => {
        if (!await confirmDialog(`Eliminare “${l.name}”?`, "La lista sparisce dal Shield. I titoli restano nella libreria.",
          { ok: "Elimina", danger: true })) return;
        try { await api(`/api/lists/${l.id}`, { method: "DELETE" }); toast("Lista eliminata"); refresh(); } catch (e) { toastError(e); }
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
          toast(`“${c.title}” tolto dalla lista`);
          refresh();
        }, { small: true, kind: "ghost", iconName: "del", title: "Togli dalla lista" })))));
  } catch (e) { toastError(e); }
}
