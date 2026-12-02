// Privacy policy opens as a panel on the same page (also from the link xenonlm.com/#privacy).
const dlg = document.getElementById("privacy");
const clean = () => history.replaceState(null, "", location.pathname + location.search);
const open = () => { if (!dlg.open) dlg.showModal(); };
document.getElementById("open-privacy").onclick = () => { history.replaceState(null, "", "#privacy"); open(); };
dlg.querySelector("[data-close]").onclick = () => dlg.close();
dlg.addEventListener("click", (e) => { if (e.target === dlg) dlg.close(); });
dlg.addEventListener("close", clean);
if (location.hash === "#privacy") open();
addEventListener("hashchange", () => { if (location.hash === "#privacy") open(); });
