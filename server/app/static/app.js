// Control panel shell: login / first-time setup, sidebar, hash routing (#/cartelle, #/libreria/123 …).
import { api, h, clear, icon, btn, toastError } from "./ui.js";
import { t, setLang } from "./i18n.js";
import * as overview from "./views/overview.js";
import * as folders from "./views/folders.js";
import * as scans from "./views/scans.js";
import * as library from "./views/library.js";
import * as extras from "./views/extras.js";
import * as lists from "./views/lists.js";
import * as network from "./views/network.js";
import * as settings from "./views/settings.js";
import * as maintenance from "./views/maintenance.js";

// Paths are URLs and stay Italian; labels are looked up at render time (the language can change).
const ROUTES = [
  { path: "", key: "nav.overview", icon: "home", view: overview },
  { path: "cartelle", key: "nav.folders", icon: "folder", view: folders },
  { path: "scansioni", key: "nav.scans", icon: "scan", view: scans },
  { path: "libreria", key: "nav.library", icon: "movie", view: library },
  { path: "extra", key: "nav.extras", icon: "play", view: extras },
  { path: "liste", key: "nav.lists", icon: "list", view: lists },
  { path: "connessione", key: "nav.network", icon: "speed", view: network },
  { path: "impostazioni", key: "nav.settings", icon: "settings", view: settings },
  { path: "manutenzione", key: "nav.maintenance", icon: "tools", view: maintenance },
];

const root = document.getElementById("app");
let main, nav, cleanup = null, version = "";

async function start() {
  let s;
  try {
    s = await api("/api/admin/session");
  } catch (e) {
    clear(root, h("div", { class: "login" }, h("h2", {}, t("api.unreachable")), h("p", {}, e.message),
      btn(t("login.retry"), start, { kind: "primary" })));
    root.className = "boot";
    return;
  }
  version = s.version;
  setLang(s.panel_language || "it");
  document.title = t("login.docTitle");
  if (s.logged_in) shell();
  else loginScreen(s.setup);
}

function loginScreen(setup) {
  root.className = "boot";
  const pw = h("input", { type: "password", autocomplete: setup ? "new-password" : "current-password", placeholder: t("login.password") });
  const pw2 = setup ? h("input", { type: "password", autocomplete: "new-password", placeholder: t("login.repeat") }) : null;
  const err = h("p", { style: { color: "var(--bad)", display: "none" } });
  const submit = async (e) => {
    e.preventDefault();
    err.style.display = "none";
    try {
      if (setup && pw.value !== pw2.value) throw new Error(t("login.mismatch"));
      await api(setup ? "/api/admin/setup" : "/api/admin/login", { method: "POST", body: { password: pw.value } });
      shell();
    } catch (ex) {
      err.textContent = ex.message;
      err.style.display = "";
    }
  };
  clear(root, h("form", { class: "login", onsubmit: submit },
    h("div", { class: "boot-mark" }, h("img", { src: "/static/icon.svg", alt: "" }), h("span", {}, "Filmografo")),
    h("h2", {}, setup ? t("login.welcome") : t("login.title")),
    h("p", {}, setup ? t("login.setupText") : t("login.text")),
    pw, pw2, err,
    h("button", { class: "btn primary", type: "submit" }, setup ? t("login.setupSubmit") : t("login.submit"))));
  setTimeout(() => pw.focus(), 30);
}

function shell() {
  root.className = "shell";
  nav = h("nav", {}, ROUTES.map((r) => h("a", { href: `#/${r.path}`, "data-path": r.path }, icon(r.icon), h("span", {}, t(r.key)))));
  main = h("main");
  clear(root,
    h("aside", { class: "side" },
      h("div", { class: "brand" }, h("img", { src: "/static/icon.svg", alt: "" }), h("span", {}, "Filmografo")),
      nav,
      h("div", { class: "foot" },
        h("span", {}, t("shell.server", { version })),
        btn(t("shell.logout"), logout, { kind: "ghost", small: true, iconName: "logout" }))),
    main);
  route();
}

async function logout() {
  try { await api("/api/admin/logout", { method: "POST" }); } catch (e) { toastError(e); }
  loginScreen(false);
}

// Each history entry remembers how far down its page was (history.state.y), so Back and Forward land where
// you left the page instead of at the top. A link click makes a new entry with no state: that starts at the top.
history.scrollRestoration = "manual";
let saveTimer, restoring = null;
function saveScroll() {
  clearTimeout(saveTimer);
  if (!restoring) history.replaceState({ ...history.state, y: window.scrollY }, "");
}
window.addEventListener("scroll", () => { clearTimeout(saveTimer); saveTimer = setTimeout(saveScroll, 150); }, { passive: true });
// A click that opens another page: save before the hash changes, the debounce would be too late.
document.addEventListener("click", saveScroll, true);

// Views draw asynchronously, so the page is too short for the saved position at first: follow it as it grows,
// for up to 4 s, and give up as soon as you scroll or press a key yourself.
const STOP = ["wheel", "touchstart", "keydown", "mousedown"];
function restoreScroll(y) {
  let timer;
  const grow = new ResizeObserver(() => step());
  const done = () => {
    grow.disconnect();
    clearTimeout(timer);
    for (const ev of STOP) window.removeEventListener(ev, done, true);
    if (restoring === done) restoring = null;
  };
  const step = () => {
    const max = document.documentElement.scrollHeight - window.innerHeight;
    window.scrollTo(0, Math.min(y, max));
    if (max >= y) done();
  };
  restoring = done;
  for (const ev of STOP) window.addEventListener(ev, done, { capture: true, passive: true });
  timer = setTimeout(done, 4000);
  grow.observe(main);
  step();
}

function route() {
  if (!main) return;
  clearTimeout(saveTimer);
  restoring?.();
  const y = history.state?.y || 0;
  const [pathPart, query = ""] = location.hash.replace(/^#\/?/, "").split("?");
  const [path, ...rest] = pathPart.split("/");
  const params = new URLSearchParams(query);
  const r = ROUTES.find((x) => x.path === path) || ROUTES[0];
  for (const a of nav.querySelectorAll("a")) a.classList.toggle("active", a.dataset.path === r.path);
  cleanup?.();
  cleanup = null;
  clear(main);
  window.scrollTo(0, 0);
  document.title = `${t(r.key)} · Filmografo`;
  try {
    cleanup = r.view.render(main, rest.map(decodeURIComponent), params) || null;
  } catch (e) {
    console.error(e);
    toastError(e);
  }
  if (y) restoreScroll(y);
}

window.addEventListener("hashchange", route);
// Settings changed the panel language: rebuild the sidebar and the current view.
window.addEventListener("fg:lang", () => { if (main) shell(); });
window.addEventListener("fg:logout", () => { if (main) { main = null; cleanup?.(); loginScreen(false); } });
start();
