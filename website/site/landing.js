const dlg = document.getElementById("privacy");
const body = document.getElementById("p-body");
const MONTHS = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"];
const str = (v, n) => (typeof v === "string" && v.length <= n ? v : "");
let loaded = null;
function el(tag, cls, text) { const e = document.createElement(tag); if (cls) e.className = cls; e.textContent = text; return e; }
function render(j) {
  if (!j || typeof j !== "object" || !Array.isArray(j.sections)) throw new Error("bad policy");
  const out = [], m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(str(j.updated, 10));
  if (m && +m[2] >= 1 && +m[2] <= 12) out.push(el("p", "upd", `Last updated: ${+m[3]} ${MONTHS[+m[2] - 1]} ${m[1]}`));
  const intro = str(j.intro, 2000); if (intro) out.push(el("p", "", intro));
  for (const s of j.sections.slice(0, 30)) {
    const h = str(s && s.h, 200), ps = s && Array.isArray(s.p) ? s.p.slice(0, 60).map((x) => str(x, 2000)).filter(Boolean) : [];
    if (!h && !ps.length) continue;
    if (h) out.push(el("h3", "", h));
    for (const t of ps) out.push(el("p", "", t));
  }
  if (out.length < 2) throw new Error("empty policy");
  body.replaceChildren(...out);
}
function load() {
  loaded ||= fetch("/privacy.json", { cache: "no-cache" }).then((r) => { if (!r.ok) throw new Error(r.status); return r.json(); }).then(render)
    .catch(() => { loaded = null; document.getElementById("p-fail").hidden = false; })
    .finally(() => body.removeAttribute("aria-busy"));
}
const clean = () => history.replaceState(null, "", location.pathname + location.search);
const open = () => { load(); if (!dlg.open) dlg.showModal(); };
document.getElementById("open-privacy").onclick = () => { history.replaceState(null, "", "#privacy"); open(); };
dlg.querySelector("[data-close]").onclick = () => dlg.close();
dlg.addEventListener("click", (e) => { if (e.target === dlg) dlg.close(); });
dlg.addEventListener("close", clean);
if (location.hash === "#privacy") open();
addEventListener("hashchange", () => { if (location.hash === "#privacy") open(); });
