// Control panel shell: login / first-time setup, sidebar, hash routing (#/cartelle, #/libreria/123 …).
import { api, h, clear, icon, btn, toastError } from "./ui.js";
import * as overview from "./views/overview.js";
import * as folders from "./views/folders.js";
import * as scans from "./views/scans.js";
import * as library from "./views/library.js";
import * as lists from "./views/lists.js";
import * as network from "./views/network.js";
import * as settings from "./views/settings.js";
import * as maintenance from "./views/maintenance.js";

const ROUTES = [
  { path: "", label: "Panoramica", icon: "home", view: overview },
  { path: "cartelle", label: "Cartelle", icon: "folder", view: folders },
  { path: "scansioni", label: "Scansioni", icon: "scan", view: scans },
  { path: "libreria", label: "Libreria", icon: "movie", view: library },
  { path: "liste", label: "Liste", icon: "list", view: lists },
  { path: "connessione", label: "Connessione", icon: "speed", view: network },
  { path: "impostazioni", label: "Impostazioni", icon: "settings", view: settings },
  { path: "manutenzione", label: "Manutenzione", icon: "tools", view: maintenance },
];

const root = document.getElementById("app");
let main, nav, cleanup = null, version = "";

async function start() {
  let s;
  try {
    s = await api("/api/admin/session");
  } catch (e) {
    clear(root, h("div", { class: "login" }, h("h2", {}, "Server non raggiungibile"), h("p", {}, e.message),
      btn("Riprova", start, { kind: "primary" })));
    root.className = "boot";
    return;
  }
  version = s.version;
  if (s.logged_in) shell();
  else loginScreen(s.setup);
}

function loginScreen(setup) {
  root.className = "boot";
  const pw = h("input", { type: "password", autocomplete: setup ? "new-password" : "current-password", placeholder: "Password" });
  const pw2 = setup ? h("input", { type: "password", autocomplete: "new-password", placeholder: "Ripeti la password" }) : null;
  const err = h("p", { style: { color: "var(--bad)", display: "none" } });
  const submit = async (e) => {
    e.preventDefault();
    err.style.display = "none";
    try {
      if (setup && pw.value !== pw2.value) throw new Error("Le due password non coincidono");
      await api(setup ? "/api/admin/setup" : "/api/admin/login", { method: "POST", body: { password: pw.value } });
      shell();
    } catch (ex) {
      err.textContent = ex.message;
      err.style.display = "";
    }
  };
  clear(root, h("form", { class: "login", onsubmit: submit },
    h("div", { class: "boot-mark" }, h("img", { src: "/static/icon.svg", alt: "" }), h("span", {}, "Filmografo")),
    h("h2", {}, setup ? "Benvenuto" : "Pannello di controllo"),
    h("p", {}, setup
      ? "Scegli una password per il pannello. Servirà a chi apre questo indirizzo dalla rete di casa."
      : "Inserisci la password del pannello."),
    pw, pw2, err,
    h("button", { class: "btn primary", type: "submit" }, setup ? "Imposta password ed entra" : "Entra")));
  setTimeout(() => pw.focus(), 30);
}

function shell() {
  root.className = "shell";
  nav = h("nav", {}, ROUTES.map((r) => h("a", { href: `#/${r.path}`, "data-path": r.path }, icon(r.icon), h("span", {}, r.label))));
  main = h("main");
  clear(root,
    h("aside", { class: "side" },
      h("div", { class: "brand" }, h("img", { src: "/static/icon.svg", alt: "" }), h("span", {}, "Filmografo")),
      nav,
      h("div", { class: "foot" },
        h("span", {}, `Server ${version}`),
        btn("Esci", logout, { kind: "ghost", small: true, iconName: "logout" }))),
    main);
  route();
}

async function logout() {
  try { await api("/api/admin/logout", { method: "POST" }); } catch (e) { toastError(e); }
  loginScreen(false);
}

function route() {
  if (!main) return;
  const [pathPart, query = ""] = location.hash.replace(/^#\/?/, "").split("?");
  const [path, ...rest] = pathPart.split("/");
  const params = new URLSearchParams(query);
  const r = ROUTES.find((x) => x.path === path) || ROUTES[0];
  for (const a of nav.querySelectorAll("a")) a.classList.toggle("active", a.dataset.path === r.path);
  cleanup?.();
  cleanup = null;
  clear(main);
  window.scrollTo(0, 0);
  document.title = `${r.label} · Filmografo`;
  try {
    cleanup = r.view.render(main, rest.map(decodeURIComponent), params) || null;
  } catch (e) {
    console.error(e);
    toastError(e);
  }
}

window.addEventListener("hashchange", route);
window.addEventListener("fg:logout", () => { if (main) { main = null; cleanup?.(); loginScreen(false); } });
start();
