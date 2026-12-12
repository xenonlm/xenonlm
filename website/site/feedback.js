// The feedback reader. Everything from the server is shown with textContent (never as markup), so what people wrote can't run anything.
(() => {
  const SPACE = "https://haythamuwu-nano.hf.space";
  const $ = (id) => document.getElementById(id);
  let key = sessionStorage.getItem("fbk") || "", filter = "all", next = "", items = [];

  async function call(name, data) {
    const r = await fetch(`${SPACE}/gradio_api/call/${name}`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ data }) });
    if (!r.ok) throw new Error("The server didn't answer.");
    const id = (await r.json()).event_id;
    const s = await fetch(`${SPACE}/gradio_api/call/${name}/${id}`); const t = await s.text();
    const m = t.match(/event: complete\s*\ndata: (.*)/); if (!m) throw new Error("The server didn't answer.");
    return JSON.parse(m[1])[0];
  }
  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };

  function card(it) {
    const d = el("details"); const sum = el("summary");
    sum.append(el("span", "tag " + (it.rating === "down" ? "down" : "up"), it.rating === "down" ? "Bad" : it.rating === "up" ? "Good" : "?"));
    sum.append(el("span", "what", it.note || it.chat || "(no note)")); sum.append(el("span", "when", `${it.time || ""} · ${it.chat || "chat"} · from ${it.from || "?"}`));
    d.append(sum); const b = el("div", "body");
    if (it.note) b.append(el("div", "note", it.note));
    let a = 0;
    for (const m of it.messages || []) {
      if (m.role === "assistant") a++;
      const x = el("div", "msg " + m.role + (m.role === "assistant" && a === it.reply_number ? " hit" : "")); x.append(el("b", null, m.role === "user" ? "You" : "Xenon")); x.append(document.createTextNode(m.text)); b.append(x);
    }
    const row = el("div", "row"); const cp = el("button", null, "Copy"); const del = el("button", "del", "Delete");
    cp.onclick = async () => { const t = `${it.rating}: ${it.note}\n\n` + (it.messages || []).map((m) => `${m.role}: ${m.text}`).join("\n\n"); try { await navigator.clipboard.writeText(t); cp.textContent = "Copied"; setTimeout(() => (cp.textContent = "Copy"), 1200); } catch (_) {} };
    del.onclick = async () => { if (del.dataset.sure !== "1") { del.dataset.sure = "1"; del.textContent = "Tap again to delete"; return; } try { const r = await call("feedback_delete", [key, it.id]); if (r === "OK") { items = items.filter((x) => x.id !== it.id); draw(); } } catch (_) {} };
    row.append(cp, del); b.append(row); d.append(b); return d;
  }
  function draw() {
    const list = $("list"); list.replaceChildren(); const shown = items.filter((i) => filter === "all" || i.rating === filter);
    for (const it of shown) list.append(card(it));
    const info = $("info"); info.hidden = false; info.textContent = shown.length ? "" : items.length ? "Nothing in this filter." : "No feedback yet.";
    info.hidden = !info.textContent; $("more").hidden = !next;
  }
  async function load(more) {
    $("err").hidden = true;
    try {
      const r = JSON.parse(await call("feedback_list", [key, more ? next : ""]));
      if (r.error) throw new Error(r.error);
      items = more ? items.concat(r.items) : r.items; next = r.next || ""; $("gate").hidden = true; $("tools").hidden = false; sessionStorage.setItem("fbk", key); draw();
    } catch (e) {
      sessionStorage.removeItem("fbk"); $("gate").hidden = false; $("tools").hidden = true; $("err").textContent = e.message; $("err").hidden = false;
    }
  }
  $("gate").addEventListener("submit", (e) => { e.preventDefault(); key = $("key").value.trim(); $("key").value = ""; if (key) load(false); });
  $("more").onclick = () => load(true);
  $("lock").onclick = () => { sessionStorage.removeItem("fbk"); key = ""; items = []; $("list").replaceChildren(); $("tools").hidden = true; $("more").hidden = true; $("info").hidden = true; $("gate").hidden = false; };
  $("tools").addEventListener("click", (e) => { const f = e.target.dataset && e.target.dataset.f; if (!f) return; filter = f; document.querySelectorAll("#tools .chip[data-f]").forEach((c) => c.classList.toggle("on", c.dataset.f === f)); draw(); });
  if (key) load(false);
})();
