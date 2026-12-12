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

  const clip = (t, n) => { t = String(t || "").replace(/\s+/g, " ").trim(); return t.length > n ? t.slice(0, n - 1) + "…" : t; };
  // "2026-12-12 14:05 UTC" -> "Sat 12 Dec, 6:05 PM" in this browser's time zone
  const when = (t) => { const d = new Date(String(t || "").replace(" UTC", "Z").replace(" ", "T")); return isNaN(d) ? String(t || "") : d.toLocaleString("en-US", { weekday: "short", day: "numeric", month: "short", hour: "numeric", minute: "2-digit" }); };

  function card(it) {
    const d = el("details"); const sum = el("summary"); const down = it.rating === "down";
    const msgs = it.messages || []; const replies = msgs.filter((m) => m.role === "assistant").length;
    const hit = it.reply_number >= 1 && it.reply_number <= replies ? it.reply_number : replies;        // older entries counted replies across the whole chat: fall back to the last one
    let a = 0, rated = null, asked = null;
    for (const m of msgs) { if (m.role === "assistant" && ++a === hit) { rated = m; break; } if (m.role === "user") asked = m; }
    sum.append(el("span", "tag " + (down ? "down" : "up"), down ? "Bad" : "Good"));
    // the headline is what you most need: the note if there is one, else the question that was asked. It is not repeated below.
    sum.append(el("span", "what", it.note ? clip(it.note, 140) : asked ? clip(asked.text, 140) : "(no text)"));
    sum.append(el("span", "when", `${when(it.time)} · ${msgs.length} message${msgs.length === 1 ? "" : "s"} · user ${it.from || "?"}`));
    d.append(sum); const b = el("div", "body"); a = 0;
    for (const m of msgs) {
      const mine = m.role === "user"; const isHit = !mine && m === rated;
      const x = el("div", "msg " + (mine ? "user" : "bot") + (isHit ? (down ? " hit down" : " hit up") : ""));
      const who = el("div", "who", mine ? "User" : "Xenon"); if (isHit) who.append(el("span", "flag", down ? "Rated bad" : "Rated good"));
      x.append(who, el("div", "text", m.text)); b.append(x);
    }
    const row = el("div", "row"); const cp = el("button", null, "Copy"); const del = el("button", "del", "Delete"); let undo = 0;
    cp.onclick = async () => { const t = `${it.rating}${it.note ? ": " + it.note : ""}\n\n` + msgs.map((m) => `${m.role}: ${m.text}`).join("\n\n"); try { await navigator.clipboard.writeText(t); cp.textContent = "Copied"; setTimeout(() => (cp.textContent = "Copy"), 1200); } catch (_) { cp.textContent = "Couldn't copy"; } };
    del.onclick = async () => {
      if (del.dataset.sure !== "1") { del.dataset.sure = "1"; del.textContent = "Tap again to delete"; clearTimeout(undo); undo = setTimeout(() => { del.dataset.sure = ""; del.textContent = "Delete"; }, 3000); return; }
      clearTimeout(undo); del.disabled = true; del.textContent = "Deleting…";
      try { const r = await call("feedback_delete", [key, it.id]); if (r !== "OK") throw new Error(); d.classList.add("gone"); setTimeout(() => { items = items.filter((x) => x.id !== it.id); draw(); }, 180); }
      catch (_) { del.disabled = false; del.dataset.sure = ""; del.textContent = "Couldn't delete. Try again"; }
    };
    row.append(cp, del); b.append(row); d.append(b); return d;
  }
  function draw() {
    const list = $("list"); list.replaceChildren(); const shown = items.filter((i) => filter === "all" || i.rating === filter);
    for (const it of shown) list.append(card(it));
    for (const c of document.querySelectorAll("#tools .chip[data-f]")) { const f = c.dataset.f; const n = items.filter((i) => f === "all" || i.rating === f).length; c.lastChild.textContent = String(n); }
    const info = $("info"); info.hidden = false; info.textContent = shown.length ? "" : items.length ? "Nothing in this filter." : "No feedback yet.";
    info.hidden = !info.textContent; $("more").hidden = !next;
  }
  async function load(more) {
    $("err").hidden = true;
    try {
      const r = JSON.parse(await call("feedback_list", [key, more ? next : ""]));
      if (r.error) throw new Error(r.error);
      items = more ? items.concat(r.items) : r.items; next = r.next || ""; $("gate").hidden = true; $("tools").hidden = false; $("lock").hidden = false; sessionStorage.setItem("fbk", key); draw();
    } catch (e) {
      sessionStorage.removeItem("fbk"); $("gate").hidden = false; $("tools").hidden = true; $("lock").hidden = true; $("err").textContent = e.message; $("err").hidden = false;
    }
  }
  $("gate").addEventListener("submit", async (e) => { e.preventDefault(); key = $("key").value.trim(); $("key").value = ""; if (!key) return; const go = $("gate").querySelector(".go"); go.disabled = true; go.textContent = "Opening…"; await load(false); go.disabled = false; go.textContent = "Open"; });
  $("more").onclick = async () => { $("more").disabled = true; await load(true); $("more").disabled = false; };
  $("lock").onclick = () => { sessionStorage.removeItem("fbk"); key = ""; items = []; $("list").replaceChildren(); $("tools").hidden = true; $("lock").hidden = true; $("more").hidden = true; $("info").hidden = true; $("gate").hidden = false; };
  $("tools").addEventListener("click", (e) => { const t = e.target.closest(".chip"); const f = t && t.dataset.f; if (!f) return; filter = f; document.querySelectorAll("#tools .chip[data-f]").forEach((c) => c.classList.toggle("on", c.dataset.f === f)); draw(); });
  if (key) load(false);
})();
