const { createClient } = window.supabase;

// the app is exactly as tall as the VISIBLE area (keyboard, browser bars): measured, not guessed, so the message box can never slip off the bottom
const setVV = () => document.documentElement.style.setProperty("--vvh", Math.round(window.visualViewport?.height || innerHeight) + "px");
setVV(); window.visualViewport?.addEventListener("resize", setVV); addEventListener("resize", setVV); addEventListener("orientationchange", () => setTimeout(setVV, 250)); document.addEventListener("visibilitychange", setVV);

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
// every database/login call gets a time limit (so nothing hangs for a minute in silence) and reads retry once
async function tfetch(url, opts = {}) {
  const read = (opts.method || "GET") === "GET";
  for (let i = 0; ; i++) {
    const ctl = new AbortController(), t = setTimeout(() => ctl.abort(), read ? 15000 : 120000);
    if (opts.signal) { if (opts.signal.aborted) ctl.abort(); else opts.signal.addEventListener("abort", () => ctl.abort(), { once: true }); }
    try {
      const r = await fetch(url, { ...opts, signal: ctl.signal }); clearTimeout(t);
      if (read && r.status >= 500 && i < 1) { await sleep(500); continue; }
      return r;
    } catch (e) { clearTimeout(t); if (read && i < 1 && !opts.signal?.aborted) { await sleep(500); continue; } throw e; }
  }
}
const SB_URL = "%%SUPABASE_URL%%", SB_KEY = "%%SUPABASE_KEY%%";
const sb = createClient(SB_URL, SB_KEY, { global: { fetch: tfetch } });
const $ = (id) => document.getElementById(id);
const MAX_FILE_BYTES = 2 * 1024 * 1024, MAX_GIF_BYTES = 15 * 1024 * 1024, PFP_SIZE = 256;
const DEFAULTS = { temperature: 0.7, top_p: 0.9, max_reply: 512 };
const FILE_RE = /^\[File: ([^\]\n]{1,200})\]\n([\s\S]*?)\n\[End of file\](?:\n\n)?/;

const IDLE_MS = 10 * 60 * 1000;
const BOOT_IDLE = Date.now() - (store("xenon.active") || 0) > IDLE_MS;                 // decided before anything touches the clock: was the app unused for 10+ minutes?
let lastTouch = 0;
function touch(force) { const n = Date.now(); if (force || n - lastTouch > 15000) { lastTouch = n; store("xenon.active", n); } }
const state = { user: null, profile: null, chats: [], chatsLoaded: false, chatId: null, messages: [], busy: false, signUp: false, file: null };
let grP = null;
const grPs = {};
const api = (space = "https://haythamuwu-nano.hf.space") => (grPs[space] ||= import("./vendor/gradio-client.js?v=%%V%%").then(({ Client }) => Client.connect(space + "/")).catch((e) => { delete grPs[space]; throw e; }));     // loaded on first use, one shared connection, retried if it failed

// ---------------------------------------------------------------- helpers
function store(key, val) { try { if (val === undefined) return JSON.parse(localStorage.getItem(key)); localStorage.setItem(key, JSON.stringify(val)); } catch { return null; } }
const settings = () => DEFAULTS;
function toast(msg) {
  const t = $("toast"); t.textContent = msg;
  const dock = document.querySelector(".dock"); if (dock && !$("app").hidden) t.style.bottom = Math.round(innerHeight - dock.getBoundingClientRect().top + 16) + "px";      // always a clear gap above the message box, whatever its height
  try { if (t.matches(":popover-open")) t.hidePopover(); t.showPopover(); } catch { t.hidden = false; }
  clearTimeout(toast.t); toast.t = setTimeout(() => { try { t.hidePopover(); } catch { t.hidden = true; } }, 2200);
}
if (!("showPopover" in $("toast"))) $("toast").hidden = true;
let syncN = 0;
const syncBusy = (d) => { syncN = Math.max(0, syncN + d); $("sync").hidden = syncN === 0; };
let retryT = 0, lastSync = 0;
const offlineMsg = () => (navigator.onLine ? "Can't reach the server right now. Your chats are safe." : "You're offline. Your chats are safe.");
function netBanner(msg) { clearTimeout(retryT); $("net-banner").hidden = !msg; if (msg) { $("net-text").textContent = msg; retryT = setTimeout(() => refreshAll(), 8000); } }
function friendly(err) {
  const m = String(err?.message || err || "");
  if (/quota/i.test(m)) return "You've used today's free GPU time. Try again later.";
  if (!navigator.onLine || /failed to fetch|networkerror|load failed|network|abort|timed? ?out/i.test(m)) return "Lost the connection. Tap retry.";
  return m || "Something went wrong.";
}
const esc = (s) => s.replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);
const isHtmlBlock = (lang, c) => /^(html?|xhtml)$/i.test(lang) || (!lang && /^\s*(<!doctype html|<html[\s>])/i.test(c.replace(/&lt;/g, "<")));   // blocks that can be previewed
const format = (t) => esc(t).replace(/```([\w+-]*)\n?([\s\S]*?)(?:```|$)/g, (_, lang, c) => `<div class="codeblock"><div class="cb-head"><span class="cb-lang">${lang || "code"}</span><span class="cb-tools">${isHtmlBlock(lang, c) ? '<button type="button" class="cb-btn cb-prev" aria-label="Preview" title="Preview"><svg><use href="#i-file"/></svg></button>' : ""}<button type="button" class="cb-btn cb-copy" aria-label="Copy" title="Copy"><svg><use href="#i-copy"/></svg></button></span></div><pre><code>${c}</code></pre></div>`).replace(/`([^`\n]+)`/g, "<code>$1</code>").replace(/\*\*([^*\n]+)\*\*/g, "<strong>$1</strong>");
const V1_REASON = /^(Let me |I split |I need |I compare |First, |The numbers |One of those |Distance |Each |Multiplication |Brackets |Division |\d+% |You told me |That is not right|\d+ x \d+|In the ones place)/;
function splitThink(t, live) {
  const m = t.match(/^\s*<think>([\s\S]*?)(<\/think>|$)([\s\S]*)$/);
  if (m) return { think: m[1].trim(), answer: m[3].trim(), done: m[2] === "</think>" };
  const i = t.search(/(^|\s)Answer:\s/);
  if (i > 0) { const think = t.slice(0, i).trim(); const answer = t.slice(i).replace(/^\s*Answer:\s*/, "").trim(); if (think.split(/\s+/).length >= 6) return { think, answer, done: true }; }
  if (live && V1_REASON.test(t.trim())) return { think: t.trim(), answer: "", done: false };
  return { think: "", answer: t, done: true };
}
// live text: finished lines are rendered once and kept; only the line being written is redrawn (the cost no longer grows with the reply)
function renderLive(t, answer) {
  let st = t._live;
  if (!st || !t.contains(st.tail) || !answer.startsWith(st.src)) { t.textContent = ""; st = t._live = { done: document.createElement("span"), tail: document.createElement("span"), src: "" }; t.append(st.done, st.tail); }
  let cut = answer.lastIndexOf("\n") + 1;
  if ((answer.slice(0, cut).match(/```/g) || []).length % 2) cut = st.src.length;                 // inside an open code block: wait for it to close
  if (cut > st.src.length) { st.done.insertAdjacentHTML("beforeend", format(answer.slice(st.src.length, cut))); st.src = answer.slice(0, cut); }
  st.tail.innerHTML = format(answer.slice(st.src.length));
}
function renderAssistant(el, text, live, secs, search) {
  const { think, answer, done } = splitThink(text, live);
  let box = el.querySelector(".think");
  if (think || (live && /^\s*<think>/.test(text))) {
    if (!box) {
      box = document.createElement("div"); box.className = "think" + (live ? " open" : "");
      box.innerHTML = `<button type="button" class="think-head"><span class="think-label"></span><svg class="think-chev"><use href="#i-chev"/></svg></button><div class="think-wrap"><div class="think-inner"><div class="think-body"></div></div></div>`;
      box.querySelector(".think-head").onclick = () => { box.classList.toggle("open"); box.dataset.user = "1"; };
      el.querySelector(".text").before(box);
    }
    const thinking = live && !done;
    box.classList.toggle("live", thinking);
    const s = secs ? Math.max(1, Math.round(secs)) : 0;
    box.querySelector(".think-label").textContent = thinking ? "Thinking" : s ? `Thought for ${s} second${s === 1 ? "" : "s"}` : "Thought process";
    const body = box.querySelector(".think-body");
    if (body.textContent !== think) { body.textContent = think; if (thinking) body.scrollTop = body.scrollHeight; }
    if (live && done && !box.dataset.folded) { box.dataset.folded = "1"; if (!box.dataset.user) box.classList.remove("open"); }
  }
  const t = el.querySelector(".text");
  if (live) { if (answer || think || !t.querySelector(".thinking")) renderLive(t, answer); } else { t._live = null; t.innerHTML = linkSources(format(answer), search); } t.hidden = !answer && !(live && !think);
  if (answer && live && done && !t.dataset.shown) { t.dataset.shown = "1"; t.classList.add("answer-in"); }
}
// "Sources: a.com, b.com": the domain names themselves are the links (the server already checked every link; unchecked old ones are checked on click)
function linkSources(html, search) {
  const list = sourceList(search); if (!list.length) return html;
  return html.replace(/(^|\n)(Sources?:\s*)([^\n]+)$/i, (m, a, b, c) => a + b + c.replace(/[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, (d) => { const i = list.findIndex((r) => r.domain.toLowerCase() === d.toLowerCase()); return i < 0 ? d : `<a class="src" href="#" data-i="${i}">${d}</a>`; }));
}
const sourceList = (search) => (search?.results || []).filter((r) => (search.sources || []).includes(r.domain));
async function openLink(r) {
  const url = r?.url || ""; if (!/^https:\/\//i.test(url)) return toast("Blocked: that link isn't secure");
  if (!r.safe) {                                                                       // older reply that was never checked: check now
    toast("Checking the link…"); let ok = false;
    try { ok = (await (await api()).predict("/check_link", { access_token: await token(), url })).data[0] === "OK"; } catch {}
    if (!ok) return toast("Blocked: that link isn't safe");
  }
  window.open(url, "_blank", "noopener,noreferrer");
}
function copyCode(btn) {                       // copy the block's text; if the clipboard refuses, select it so the user can copy by hand
  const code = btn.closest(".codeblock").querySelector("code");
  const reset = (id) => { btn.innerHTML = `<svg><use href="#i-${id}"/></svg>`; btn.title = id === "check" ? "Copied" : "Copy"; setTimeout(() => { btn.innerHTML = '<svg><use href="#i-copy"/></svg>'; btn.title = "Copy"; }, 1600); };
  const select = () => { const r = document.createRange(); r.selectNodeContents(code); const s = getSelection(); s.removeAllRanges(); s.addRange(r); reset("check"); };
  try { navigator.clipboard.writeText(code.textContent).then(() => reset("check"), select); } catch { select(); }
}
function openPreview(btn) {                    // the code runs in a sandboxed frame on its own page (no access to this site, the account or its storage)
  const html = btn.closest(".codeblock").querySelector("code").textContent.slice(0, 200000), dlg = $("preview-dlg"), box = $("preview-box");
  const f = document.createElement("iframe"); f.setAttribute("sandbox", "allow-scripts allow-forms allow-popups"); f.title = "Preview"; f.src = "/preview-frame?v=%%V%%";
  f.onload = () => f.contentWindow.postMessage(html, "*"); box.replaceChildren(f); dlg.onclose = () => box.replaceChildren(); dlg.showModal();
}
$("messages").addEventListener("click", (e) => {
  const cp = e.target.closest(".cb-copy"); if (cp) { copyCode(cp); return; }
  const pv = e.target.closest(".cb-prev"); if (pv) { openPreview(pv); return; }
  const a = e.target.closest("a.src"); if (!a) return; e.preventDefault();
  const m = a.closest(".msg")?._m; const r = m && sourceList(m.search)[+a.dataset.i]; if (r) openLink(r);
});
const shortTitle = (t) => { const s = t.replace(/\s+/g, " ").trim(); return s.length > 48 ? s.slice(0, 47) + "…" : s || "New chat"; };
const SPRITE = {}; document.querySelectorAll("svg.sprite symbol").forEach((y) => (SPRITE[y.id.slice(2)] = y.innerHTML));
const icon = (id) => (SPRITE[id] ? `<svg viewBox="0 0 24 24">${SPRITE[id]}</svg>` : `<svg><use href="#i-${id}"/></svg>`);
function monogram(name) {
  const ch = esc(([...(name || "").trim()][0] || "?").toUpperCase());
  return "data:image/svg+xml," + encodeURIComponent(`<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 80 80'><rect width='80' height='80' fill='#71717a'/><text x='40' y='41' text-anchor='middle' dominant-baseline='central' font-family='system-ui,-apple-system,Segoe UI,Roboto,sans-serif' font-size='34' font-weight='600' fill='#ffffff'>${ch}</text></svg>`);
}
const avatarUrl = (p) => (p ? sb.storage.from("avatars").getPublicUrl(p).data.publicUrl : monogram(state.profile?.display_name));
async function token() { const { data } = await sb.auth.getSession(); return data.session?.access_token; }
function actBtn(name, label, fn) { const b = document.createElement("button"); b.type = "button"; b.className = "act"; b.title = label; b.setAttribute("aria-label", label); b.innerHTML = icon(name); b.onclick = fn; return b; }
function closeMenus() { $("row-menu").hidden = true; $("plus-menu").hidden = true; $("model-menu").hidden = true; $("model-btn").setAttribute("aria-expanded", "false"); $("plus").setAttribute("aria-expanded", "false"); document.querySelectorAll(".more[aria-expanded=true]").forEach((b) => b.setAttribute("aria-expanded", "false")); }
document.addEventListener("click", (e) => { if (!e.target.closest(".menu, .more, .plus-wrap, .model-wrap")) closeMenus(); if (!e.target.closest("#pfp-menu, #pfp-pick")) $("pfp-menu").hidden = true; });
document.addEventListener("keydown", (e) => { if (e.key === "Escape") { closeMenus(); closeSide(); } });
function closeDlg(d) { if (d.open) d.close(); }
document.querySelectorAll("[data-close]").forEach((b) => (b.onclick = () => closeDlg(b.closest("dialog"))));
document.querySelectorAll("dialog").forEach((d) => { d.addEventListener("click", (e) => { if (e.target === d) closeDlg(d); }); d.addEventListener("cancel", (e) => { e.preventDefault(); closeDlg(d); }); });

// ---------------------------------------------------------------- password boxes (sign out, delete account) + the eye on password fields
function setEye(b, show) { const i = $(b.dataset.eye); i.type = show ? "text" : "password"; b.setAttribute("aria-pressed", String(show)); b.setAttribute("aria-label", show ? "Hide password" : "Show password"); b.innerHTML = icon(show ? "eye-off" : "eye"); }
document.querySelectorAll(".eye").forEach((b) => (b.onclick = () => { setEye(b, $(b.dataset.eye).type === "password"); $(b.dataset.eye).focus(); }));
const verifier = createClient(SB_URL, SB_KEY, { auth: { persistSession: false, autoRefreshToken: false, detectSessionInUrl: false, storageKey: "xenon-verify" }, global: { fetch: tfetch } });
async function checkPassword(pw) {
  const { error } = await verifier.auth.signInWithPassword({ email: state.user.email, password: pw });
  if (error) return /invalid/i.test(error.message) ? "Wrong password." : friendly(error);
  verifier.auth.signOut({ scope: "local" }).catch(() => {}); return null;
}
function passwordGate({ title, text, yes, danger = false, action }) {
  return new Promise((resolve) => {
    const dlg = $("pw-dlg"), inp = $("pw-input"), err = $("pw-error"), btn = $("pw-yes"); let done = false;
    $("pw-title").textContent = title; $("pw-text").textContent = text; btn.textContent = yes; btn.className = "btn grow " + (danger ? "danger-fill" : "primary");
    inp.value = ""; err.textContent = ""; setEye(dlg.querySelector(".eye"), false); btn.disabled = false;
    $("pw-form").onsubmit = async (e) => {
      e.preventDefault(); if (!inp.value) return inp.focus();
      btn.disabled = true; err.textContent = ""; let msg; try { msg = await action(inp.value); } catch (x) { msg = friendly(x); }
      btn.disabled = false; if (msg) { err.textContent = msg; inp.select(); return; }
      done = true; closeDlg(dlg); resolve(true);
    };
    $("pw-no").onclick = () => closeDlg(dlg);
    dlg.onclose = () => { inp.value = ""; if (!done) resolve(false); };
    dlg.showModal(); inp.focus();
  });
}

// ---------------------------------------------------------------- cache (instant loads) + where you were
const ck = (k) => `xenon.${state.user?.id}.${k}`;
let cacheT = 0;
const cacheMsgs = () => {                                                              // snapshot now, write to disk a moment later (localStorage is synchronous)
  if (!state.chatId) return; const key = ck("msgs." + state.chatId), snap = state.messages.filter((m) => m.id).slice(-200);
  clearTimeout(cacheT); cacheT = setTimeout(() => (window.requestIdleCallback || ((f) => f()))(() => store(key, snap), { timeout: 2000 }), 600);
};
function saveSpot() { if (state.user) store(ck("spot"), { chatId: state.chatId, scroll: $("messages").scrollTop, atBottom: nearBottom() }); }
const nearBottom = () => { const b = $("messages"); return b.scrollHeight - b.scrollTop - b.clientHeight < 80; };
const draftKey = () => ck("draft." + (state.chatId || "new"));
function restoreDraft() { if (state.editing) return; input.value = store(draftKey()) || ""; input.style.height = "auto"; input.style.height = Math.min(input.scrollHeight, 220) + "px"; syncSend(); }
let spotT = 0;

// ---------------------------------------------------------------- auth
$("auth-toggle").onclick = () => {
  state.signUp = !state.signUp;
  $("auth-submit").textContent = state.signUp ? "Create account" : "Sign in";
  $("auth-toggle").textContent = state.signUp ? "I have an account" : "Create an account";
  $("auth-pass").autocomplete = state.signUp ? "new-password" : "current-password";
  $("auth-error").textContent = "";
};
$("auth-form").onsubmit = async (e) => {
  e.preventDefault(); $("auth-error").textContent = ""; $("auth-submit").disabled = true;
  const email = $("auth-email").value.trim(), password = $("auth-pass").value;
  const { error } = state.signUp ? await sb.auth.signUp({ email, password }) : await sb.auth.signInWithPassword({ email, password });
  $("auth-submit").disabled = false; if (error) $("auth-error").textContent = error.message;
};
function storedUser() { try { for (const k of Object.keys(localStorage)) if (/^sb-.*-auth-token$/.test(k)) { const u = JSON.parse(localStorage.getItem(k))?.user; if (u?.id) return u; } } catch {} return null; }
sb.auth.onAuthStateChange((ev, session) => setTimeout(() => { if (session) enter(session.user); else if (ev === "SIGNED_OUT" || !storedUser()) leave(); }, 0));      // a failed refresh while offline keeps you in the app
async function enter(user) {
  if (state.user?.id === user.id) return;
  state.user = user; $("auth").hidden = true; $("app").hidden = false; $("splash").hidden = true;
  setTimeout(() => api().catch(() => {}), 700);
  const cp = store(ck("profile")); if (cp) { state.profile = cp; paintProfile(); }
  const cc = store(ck("chats")); if (cc) { state.chats = cc; state.chatsLoaded = true; }
  renderChats();
  const spot = store(ck("spot"));
  if (!BOOT_IDLE && spot?.chatId && (cc || []).some((c) => c.id === spot.chatId)) openChat(spot.chatId, spot); else newChat();
  touch(true);
  loadProfile();
  const ok = await loadChats(); netBanner(ok ? "" : offlineMsg());
  if (ok && state.chatId && !state.chats.some((c) => c.id === state.chatId)) newChat();
}
function leave() { clearTimeout(retryT); $("net-banner").hidden = true; state.user = null; state.chats = []; state.chatsLoaded = false; state.chatId = null; $("app").hidden = true; $("auth").hidden = false; $("splash").hidden = true; }

// ---------------------------------------------------------------- profile
async function loadProfile() {
  const { data, error } = await sb.from("profiles").select("display_name,avatar_path").eq("id", state.user.id).single();
  if (error && error.code !== "PGRST116") { if (!state.profile) { state.profile = { display_name: "You", avatar_path: null }; paintProfile(); } return; }       // network trouble: keep what we have
  state.profile = data || { display_name: "You", avatar_path: null }; paintProfile(); store(ck("profile"), state.profile);
}
function paintProfile() { $("me-name").textContent = state.profile.display_name; $("me-avatar").src = avatarUrl(state.profile.avatar_path); $("open-profile").setAttribute("aria-label", state.profile.display_name + ", settings"); }
$("profile-save").onclick = async () => {
  const name = $("name-input").value.trim().slice(0, 40); if (!name) return $("name-input").focus();
  $("profile-save").disabled = true;
  const { error } = await sb.from("profiles").update({ display_name: name }).eq("id", state.user.id);
  $("profile-save").disabled = false; if (error) return toast("Couldn't save");
  state.profile.display_name = name; paintProfile(); store(ck("profile"), state.profile); $("pfp-preview").src = avatarUrl(state.profile.avatar_path); $("name-input").blur(); toast("Saved");
};
$("pfp-pick").onclick = (e) => { e.stopPropagation(); if (!state.profile.avatar_path) return $("pfp-file").click(); const m = $("pfp-menu"); m.hidden = !m.hidden; };
$("pfp-change").onclick = () => { $("pfp-menu").hidden = true; $("pfp-file").click(); };
$("pfp-remove").onclick = async () => {
  $("pfp-menu").hidden = true; const old = state.profile.avatar_path; if (!old) return;
  const { error } = await sb.from("profiles").update({ avatar_path: null }).eq("id", state.user.id); if (error) return toast("Couldn't remove photo");
  sb.storage.from("avatars").remove([old]); state.profile.avatar_path = null; $("pfp-preview").src = avatarUrl(null); paintProfile(); toast("Photo removed");
};
$("pfp-file").onchange = async () => {
  const f = $("pfp-file").files[0]; $("pfp-file").value = ""; if (!f) return;
  const type = f.type;
  if (!["image/png", "image/jpeg", "image/gif", "image/webp"].includes(type)) return toast("Use a PNG, JPG, WebP or GIF.");
  if (type === "image/gif" && f.size > MAX_GIF_BYTES) return toast("That GIF is too big (max 15 MB).");
  const crop = await cropDialog(f); if (!crop) return;
  $("pfp-spin").hidden = false;
  try {
    const isGif = type === "image/gif"; const blob = isGif ? await cropGif(f, crop) : await cropStill(f, crop);           // only the visible circle area is ever saved
    const ext = isGif ? "gif" : "webp"; const path = `${state.user.id}/avatar-${Date.now()}.${ext}`;
    const up = await sb.storage.from("avatars").upload(path, blob, { contentType: blob.type, cacheControl: "31536000" }); if (up.error) throw up.error;
    const old = state.profile.avatar_path;
    const { error } = await sb.from("profiles").update({ avatar_path: path }).eq("id", state.user.id); if (error) throw error;
    if (old) sb.storage.from("avatars").remove([old]);
    state.profile.avatar_path = path; $("pfp-preview").src = avatarUrl(path); paintProfile(); toast("Photo updated");
  } catch (err) { console.error(err); toast(err.message?.startsWith("ERR") ? err.message.slice(4).trim() : "Upload failed. Try another picture."); }
  finally { $("pfp-spin").hidden = true; }
};
function cropDialog(file) {
  return new Promise(async (resolve) => {
    const dlg = $("crop-dlg"), stage = $("crop-stage"), img = $("crop-img"), zoom = $("crop-zoom"), url = URL.createObjectURL(file);
    img.src = url; try { await img.decode(); } catch {}
    const iw = img.naturalWidth, ih = img.naturalHeight; if (!iw || !ih) { URL.revokeObjectURL(url); toast("Couldn't open that picture."); return resolve(null); }
    let finished = false, base = 1, z = 1, tx = 0, ty = 0; const S = () => stage.clientWidth;
    const paint = () => { const sc = base * z, s = S(); tx = Math.min(0, Math.max(s - iw * sc, tx)); ty = Math.min(0, Math.max(s - ih * sc, ty)); img.style.width = iw + "px"; img.style.height = ih + "px"; img.style.transform = `translate(${tx}px,${ty}px) scale(${sc})`; };
    const setZoom = (nz, cx = S() / 2, cy = S() / 2) => { const old = base * z; z = Math.min(4, Math.max(1, nz)); const ns = base * z; tx = cx - ((cx - tx) * ns) / old; ty = cy - ((cy - ty) * ns) / old; zoom.value = z; paint(); };
    dlg.showModal(); base = S() / Math.min(iw, ih); z = 1; zoom.value = 1; tx = (S() - iw * base) / 2; ty = (S() - ih * base) / 2; paint();
    const pts = new Map(); let last = 0; const dist = () => { const [a, b] = [...pts.values()]; return Math.hypot(a[0] - b[0], a[1] - b[1]); };
    stage.onpointerdown = (e) => { stage.setPointerCapture(e.pointerId); pts.set(e.pointerId, [e.clientX, e.clientY]); last = pts.size === 2 ? dist() : 0; };
    stage.onpointermove = (e) => {
      const p = pts.get(e.pointerId); if (!p) return;
      if (pts.size === 1) { tx += e.clientX - p[0]; ty += e.clientY - p[1]; pts.set(e.pointerId, [e.clientX, e.clientY]); paint(); }
      else { pts.set(e.pointerId, [e.clientX, e.clientY]); const d = dist(); if (last) { const r = stage.getBoundingClientRect(), [a, b] = [...pts.values()]; setZoom((z * d) / last, (a[0] + b[0]) / 2 - r.left, (a[1] + b[1]) / 2 - r.top); } last = d; }
    };
    stage.onpointerup = stage.onpointercancel = (e) => { pts.delete(e.pointerId); last = 0; };
    stage.onwheel = (e) => { e.preventDefault(); setZoom(z * (e.deltaY < 0 ? 1.08 : 0.93)); };
    zoom.oninput = () => setZoom(Number(zoom.value));
    $("crop-save").onclick = () => { finished = true; const sc = base * z, size = Math.min(S() / sc, iw, ih); const out = { x: Math.max(0, Math.min(iw - size, -tx / sc)), y: Math.max(0, Math.min(ih - size, -ty / sc)), size }; closeDlg(dlg); resolve(out); };
    $("crop-cancel").onclick = () => closeDlg(dlg);
    dlg.onclose = () => { URL.revokeObjectURL(url); if (!finished) resolve(null); };
  });
}
async function cropStill(file, c) {
  const bmp = await createImageBitmap(file), cv = document.createElement("canvas"); cv.width = cv.height = PFP_SIZE;
  const g = cv.getContext("2d"); g.imageSmoothingQuality = "high"; g.drawImage(bmp, c.x, c.y, c.size, c.size, 0, 0, PFP_SIZE, PFP_SIZE);
  const blob = await new Promise((r) => cv.toBlob(r, "image/webp", 0.92)); if (!blob) throw new Error("ERR Couldn't process this picture."); return blob;
}
async function cropGif(file, c) {
  const b64 = await new Promise((res, rej) => { const r = new FileReader(); r.onload = () => res(r.result.split(",")[1]); r.onerror = rej; r.readAsDataURL(file); });
  const s = (await (await api()).predict("/crop_avatar", { access_token: await token(), b64, x: c.x, y: c.y, size: c.size })).data[0];
  if (s.startsWith("ERR")) throw new Error(s);
  const bin = atob(s), arr = new Uint8Array(bin.length); for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
  return new Blob([arr], { type: "image/gif" });
}
const wipeLocal = () => { try { Object.keys(localStorage).filter((k) => k.startsWith(`xenon.${state.user?.id}.`) || k.startsWith("sb-")).forEach((k) => localStorage.removeItem(k)); } catch {} };
$("sign-out").onclick = async () => {
  closeDlg($("settings-dlg"));
  if (!(await passwordGate({ title: "Sign out?", text: "Enter your password to sign out.", yes: "Sign out", action: checkPassword }))) return;
  wipeLocal(); await sb.auth.signOut();
};
$("delete-account").onclick = async () => {
  closeDlg($("settings-dlg"));
  const ok = await passwordGate({ title: "Delete your account?", text: "Your login, chats, messages and profile picture are deleted forever. Enter your password to confirm.", yes: "Delete account", danger: true,
    action: async (pw) => { const r = String((await (await api()).predict("/delete_account", { access_token: await token(), password: pw })).data[0]); return r === "OK" ? null : r.replace(/^ERR\s*/, ""); } });
  if (!ok) return;
  wipeLocal(); sb.auth.signOut({ scope: "local" }).catch(() => {}); leave(); toast("Account deleted");
};

// ---------------------------------------------------------------- chat list
async function loadChats() {
  syncBusy(1);
  try {
    const { data, error } = await sb.from("chats").select("id,title,status,updated_at,context_tokens").order("updated_at", { ascending: false }).limit(300);
    if (error) throw error;                                                           // an error must NEVER look like "no chats"
    state.chats = data; state.chatsLoaded = true; renderChats(); store(ck("chats"), state.chats); lastSync = Date.now(); applyPendingOpen(); return true;
  } catch (e) { console.error(e); return false; }
  finally { syncBusy(-1); }
}
async function refreshAll() {
  if (!state.user) return;
  if (!storedUser()) return leave();
  const ok = await loadChats(); let ok2 = true;
  if (ok && state.chatId && !state.busy && !state.generating) ok2 = await syncMessages(state.chatId);
  netBanner(ok && ok2 ? "" : offlineMsg());
}
$("net-retry").onclick = () => refreshAll();
document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible" && state.user && Date.now() - lastSync > 20000) refreshAll(); else if (document.visibilityState === "hidden") saveSpot(); });
window.addEventListener("online", () => refreshAll()); window.addEventListener("offline", () => netBanner(offlineMsg())); window.addEventListener("pagehide", saveSpot);
const SIDE_LIMIT = 12;
const side = { q: "", hits: new Set(), open: false, reveal: -1, t: 0, n: 0 };
let chatSig = "";
function sideEl(cls, text) { const d = document.createElement("div"); d.className = cls; if (text) d.textContent = text; return d; }
function renderChats() {
  const sig = state.chatId + "|" + state.chatsLoaded + "|" + side.q + "|" + side.open + "|" + side.hits.size + "|" + state.chats.map((c) => c.id + c.title + c.status).join(";");
  if (sig === chatSig) return; chatSig = sig;
  const list = $("chat-list"); list.replaceChildren();
  $("top-title").textContent = state.chats.find((c) => c.id === state.chatId)?.title || "";
  if (!state.chats.length) { if (state.chatsLoaded) list.append(sideEl("chat-empty", "No chats yet.")); else for (let i = 0; i < 5; i++) list.append(sideEl("chat-skel")); return sideFade(); }
  const shown = side.q ? state.chats.filter((c) => c.title.toLowerCase().includes(side.q) || side.hits.has(c.id)) : state.chats;
  if (!shown.length) { list.append(sideEl("chat-empty", "No chats match")); return sideFade(); }
  const capped = !side.q && !side.open && shown.length > SIDE_LIMIT;
  (capped ? shown.slice(0, SIDE_LIMIT) : shown).forEach((c, i) => {
    const row = document.createElement("div"); row.className = "chat-item" + (c.id === state.chatId ? " active" : ""); row.dataset.id = c.id; if (i < 14) row.style.setProperty("--n", i);
    if (side.reveal >= 0 && i >= side.reveal) { row.classList.add("reveal"); row.style.setProperty("--i", Math.min(i - side.reveal, 10)); }
    const open = document.createElement("button"); open.type = "button"; open.className = "open"; open.textContent = c.title; open.onclick = () => openChat(c.id);
    if (c.status === "full") { const t = document.createElement("span"); t.className = "full-tag"; t.textContent = "full"; open.append(t); }
    const more = document.createElement("button"); more.type = "button"; more.className = "icon-btn more"; more.setAttribute("aria-label", "Chat options"); more.setAttribute("aria-expanded", "false");
    more.onclick = (e) => { e.stopPropagation(); rowMenu(c, more); };
    row.append(open, more); list.append(row);
  });
  side.reveal = -1;
  if (!side.q && shown.length > SIDE_LIMIT) {
    const m = document.createElement("button"); m.type = "button"; m.className = "side-more" + (side.open ? " open" : "");
    m.innerHTML = '<span></span><svg><use href="#i-chev-right"/></svg>'; m.firstChild.textContent = side.open ? "Show fewer" : `Older chats · ${shown.length - SIDE_LIMIT}`;
    m.setAttribute("aria-label", side.open ? "Show fewer chats" : "Show older chats");
    m.onclick = () => { side.open = !side.open; side.reveal = side.open ? SIDE_LIMIT : -1; renderChats(); if (!side.open) list.scrollTop = 0; };
    list.append(m);
  }
  sideFade();
}
function sideFade() {
  const l = $("chat-list"), top = l.scrollTop > 1, bot = l.scrollHeight - l.scrollTop - l.clientHeight > 1;
  if (l.classList.contains("fade-t") !== top) l.classList.toggle("fade-t", top);
  if (l.classList.contains("fade-b") !== bot) l.classList.toggle("fade-b", bot);
}
$("chat-list").addEventListener("scroll", sideFade, { passive: true });
function sideFind(raw) {
  clearTimeout(side.t); const my = ++side.n;
  side.q = raw.trim().toLowerCase().slice(0, 60); side.hits = new Set(); $("side-clear").hidden = !raw; renderChats();
  const s = side.q.replace(/[*%_\\,()"]/g, " ").replace(/\s+/g, " ").trim(); if (s.length < 2 || !state.user) return;
  side.t = setTimeout(async () => {
    try {
      const { data, error } = await sb.from("messages").select("chat_id").ilike("content", `%${s}%`).order("id", { ascending: false }).limit(300);
      if (error || my !== side.n) return; side.hits = new Set(data.map((r) => r.chat_id)); renderChats();
    } catch {}
  }, 250);
}
$("side-q").addEventListener("input", () => sideFind($("side-q").value));
$("side-q").addEventListener("keydown", (e) => { if (e.key === "Enter") { e.preventDefault(); $("side-q").blur(); } });
$("side-clear").onclick = () => { $("side-q").value = ""; sideFind(""); $("side-q").focus(); };
function rowMenu(c, anchor) {
  const m = $("row-menu"); const open = !m.hidden && m.dataset.id === c.id; closeMenus(); if (open) return;
  const r = anchor.getBoundingClientRect(); m.style.top = r.bottom + 4 + "px"; m.style.left = Math.max(8, r.right - 170) + "px";
  m.dataset.id = c.id; m.hidden = false; anchor.setAttribute("aria-expanded", "true");
  $("row-rename").onclick = () => { closeMenus(); renameInline(c); };
  $("row-delete").onclick = () => { closeMenus(); deleteChat(c.id); };
}
function renameInline(c) {
  const row = document.querySelector(`.chat-item[data-id="${c.id}"]`); if (!row) return;
  const inp = document.createElement("input"); inp.value = c.title; inp.maxLength = 80; row.replaceChildren(inp); inp.focus(); inp.select();
  let done = false;
  const finish = async (save) => {
    if (done) return; done = true; const t = inp.value.trim().slice(0, 80);
    if (save && t && t !== c.title) { const { error } = await sb.from("chats").update({ title: t }).eq("id", c.id); if (error) toast("Rename failed"); else c.title = t; }
    chatSig = ""; renderChats();
  };
  inp.onkeydown = (e) => { if (e.key === "Enter") finish(true); if (e.key === "Escape") finish(false); };
  inp.onblur = () => finish(true);
}
async function deleteChat(id) {
  const { error } = await sb.from("chats").delete().eq("id", id); if (error) return toast("Delete failed");
  state.chats = state.chats.filter((c) => c.id !== id); store(ck("chats"), state.chats); try { localStorage.removeItem(ck("msgs." + id)); localStorage.removeItem(ck("draft." + id)); } catch {}
  if (state.chatId === id) newChat(); else renderChats(); toast("Chat deleted");
}

// ---------------------------------------------------------------- one chat
function newChat() { swapAnim(); if (state.editing) stopEdit(); state.chatId = null; state.messages = []; clearFile(); renderMessages(); setFull(false); renderChats(); closeSide(); restoreDraft(); saveSpot(); }
async function openChat(id, spot) {
  if (state.busy) { closeSide(); return toast("Xenon is still replying"); }
  if (state.editing) stopEdit(); state.chatId = id; clearFile(); closeSide(); renderChats(); restoreDraft();
  const box = $("messages"); setFull(state.chats.find((c) => c.id === id)?.status === "full");
  const place = () => { if (spot && !spot.atBottom) box.scrollTop = spot.scroll; else box.scrollTop = box.scrollHeight; };
  const cached = store(ck("msgs." + id));
  swapAnim();
  if (cached) { state.messages = cached; renderMessages(); place(); } else { state.messages = []; box.replaceChildren(); const k = document.createElement("div"); k.className = "msgs-skel"; k.innerHTML = "<i></i>".repeat(4); box.append(k); }
  const ok = await syncMessages(id, cached, place);
  if (state.chatId === id) netBanner(ok ? "" : offlineMsg());
  saveSpot();
}
// compare with the server; only redraw when something really changed (no flash), keep the reading position
async function syncMessages(id, cached, place) {
  syncBusy(1);
  try {
    const { data, error } = await sb.from("messages").select("id,role,content,tokens,tok_per_sec,search").eq("chat_id", id).order("id");
    if (error) throw error;
    if (state.chatId !== id || state.busy || state.generating) return true;
    const box = $("messages"), sig = (a) => (a || []).map((m) => m.id + "|" + m.content).join("\u0001");
    const have = cached ?? state.messages.filter((m) => m.id);
    if (cached === null || sig(data) !== sig(have)) {
      const keep = box.scrollTop, bottom = nearBottom(), secs = new Map(have.map((m) => [m.id, m.think_secs]));
      state.messages = data.map((m) => ({ ...m, think_secs: secs.get(m.id) || null })); renderMessages();
      if (cached === null && place) place(); else box.scrollTop = bottom ? box.scrollHeight : keep;
    }
    cacheMsgs(); lastSync = Date.now(); return true;
  } catch (e) { console.error(e); return false; }
  finally { syncBusy(-1); }
}
function setFull(full) { $("full-banner").hidden = !full; $("composer").hidden = full; const c = state.chats.find((x) => x.id === state.chatId); if (c) c.status = full ? "full" : "active"; }
function swapAnim() { const b = $("messages"); b.classList.remove("swap"); void b.offsetWidth; b.classList.add("swap"); }
function renderMessages(animIdx = -1) {
  const box = $("messages"); box.replaceChildren();
  state.messages.forEach((m, i) => { const el = msgEl(m, i === state.messages.length - 1); if (i === animIdx) el.classList.add("enter"); box.append(el); });
}
function fileChip(name, sub) { const c = document.createElement("div"); c.className = "file-chip"; c.innerHTML = `${icon("file")}<span class="name"></span><small></small>`; c.querySelector(".name").textContent = name; c.querySelector("small").textContent = sub || ""; return c; }
function msgEl(m, isLast) {
  const el = document.createElement("div"); el.className = "msg " + m.role;
  if (m.role === "user") {
    let text = m.content; const f = text.match(FILE_RE);
    if (f) { el.append(fileChip(f[1], "")); text = text.slice(f[0].length); }
    if (text.trim()) { const b = document.createElement("div"); b.className = "bubble text"; b.textContent = text; el.append(b); }
    const meta = document.createElement("div"); meta.className = "meta";
    if (m.id) { meta.append(actBtn("copy", "Copy", (e) => copy(text || m.content, e.currentTarget)), actBtn("edit", "Edit", () => startEdit(m))); }
    el.append(meta);
  } else {
    el.innerHTML = `<div class="text"></div><div class="meta"></div>`;
    el._m = m; renderAssistant(el, m.content || "", false, m.think_secs, m.search);
    fillMeta(el.querySelector(".meta"), m, isLast);
  }
  return el;
}
function fillMeta(meta, m, isLast) {
  meta.replaceChildren();
  if (m.tok_per_sec != null) { const s = document.createElement("span"); s.className = "stat"; s.textContent = `${m.tok_per_sec} tok/s · ${m.tokens} tokens`; meta.append(s); }
  meta.append(actBtn("copy", "Copy", (e) => copy(splitThink(m.content).answer || m.content, e.currentTarget)));
  if (isLast) meta.append(actBtn("redo", "Regenerate", regenerate));
}
function copy(text, btn) { navigator.clipboard.writeText(text).then(() => { btn.innerHTML = icon("check"); btn.classList.add("done"); setTimeout(() => { btn.innerHTML = icon("copy"); btn.classList.remove("done"); }, 1400); }); }

// ---------------------------------------------------------------- attachments (text only)
const OK_EXT = /\.(txt|md|markdown|csv|tsv|json|jsonl|xml|html?|log|ya?ml|ini|toml|srt|vtt|pdf)$/i, AUDIO_EXT = /\.(mp3|wav|m4a|aac|ogg|oga|opus|flac|weba|webm)$/i, MAX_TEXT_BYTES = 2 * 1024 * 1024, MAX_AUDIO_BYTES = 40 * 1024 * 1024;
$("plus").onclick = (e) => { e.stopPropagation(); const m = $("plus-menu"), open = m.hidden; closeMenus(); if (open) { m.hidden = false; $("plus").setAttribute("aria-expanded", "true"); } };
// ---- model picker: the list comes from /models.json on the site (not from this file), so a new model appears by editing that file. The page shows the saved list instantly and refreshes it quietly.
const FALLBACK_MODELS = { default: "xenon-nano", models: [{ id: "xenon-nano", name: "Xenon-Nano", maxReply: 160 }] };
let modelList = (() => { const s = store("xenon.models"); return s && Array.isArray(s.models) && s.models.length ? s : FALLBACK_MODELS; })();
const currentModel = () => { const id = store("xenon.model"); return modelList.models.find((m) => m.id === id) || modelList.models.find((m) => m.id === modelList.default) || modelList.models[0]; };
const curLevel = (m) => { const l = store("xenon.level"); return m.levels && m.levels.includes(l) ? l : "base"; };
let effortOpen = false; const LEVEL_NAME = { base: "Medium", high: "High" };
function renderModels() {
  const cur = currentModel();
  $("model-name").textContent = cur.name + (cur.levels && curLevel(cur) === "high" ? " · High" : "");
  if (effortOpen && cur.levels && cur.levels.length) {
    $("model-menu").replaceChildren(...cur.levels.map((lv) => { const b = document.createElement("button"); b.type = "button"; b.className = "menu-item"; b.setAttribute("role", "menuitemradio"); b.setAttribute("aria-checked", String(lv === curLevel(cur))); b.innerHTML = `<span></span><svg><use href="#i-check"/></svg>`; b.firstChild.textContent = LEVEL_NAME[lv] || lv; b.onclick = () => { store("xenon.level", lv); effortOpen = false; closeMenus(); renderModels(); }; return b; }));
    return;
  }
  $("model-menu").replaceChildren(...modelList.models.map((m) => { const b = document.createElement("button"); b.type = "button"; b.className = "menu-item"; b.setAttribute("role", "menuitemradio"); b.setAttribute("aria-checked", String(m.id === cur.id)); b.innerHTML = `<span></span><svg><use href="#i-check"/></svg>`; b.firstChild.textContent = m.name; b.onclick = () => { store("xenon.model", m.id); closeMenus(); renderModels(); }; return b; }));
  if (cur.levels && cur.levels.length) {
    const eb = document.createElement("button"); eb.type = "button"; eb.className = "menu-item"; eb.setAttribute("role", "menuitem"); eb.innerHTML = `<span>Effort<small></small></span><svg><use href="#i-chev"/></svg>`; eb.querySelector("small").textContent = LEVEL_NAME[curLevel(cur)];
    eb.onclick = (e) => { e.stopPropagation(); effortOpen = true; renderModels(); }; $("model-menu").append(eb);
  }
}
$("model-btn").onclick = (e) => { e.stopPropagation(); const m = $("model-menu"), open = m.hidden; effortOpen = false; renderModels(); closeMenus(); if (open) { m.hidden = false; $("model-btn").setAttribute("aria-expanded", "true"); } };
renderModels();
fetch("/models.json", { cache: "no-cache" }).then((r) => (r.ok ? r.json() : null)).then((j) => {
  if (!j || !Array.isArray(j.models)) return; const ms = j.models.filter((m) => m && typeof m.id === "string" && typeof m.name === "string" && m.id.length < 40 && m.name.length < 24).map((m) => ({ ...m, space: typeof m.space === "string" && /^https:\/\/[a-z0-9-]+\.hf\.space$/.test(m.space) ? m.space : undefined, levels: Array.isArray(m.levels) ? m.levels.filter((l) => l === "base" || l === "high") : undefined, maxReply: Number.isFinite(m.maxReply) ? Math.min(m.maxReply, 4096) : undefined })).slice(0, 8);
  if (!ms.length) return; modelList = { default: ms.some((m) => m.id === j.default) ? j.default : ms[0].id, models: ms }; store("xenon.models", modelList); renderModels();
}).catch(() => {});
$("m-file").onclick = () => { closeMenus(); if (!state.editing) $("file").click(); };
$("m-web").onclick = (e) => { e.stopPropagation(); toast("Web search isn't available yet"); };
$("file").onchange = async () => {
  const f = $("file").files[0]; $("file").value = ""; if (!f) return;
  const audio = AUDIO_EXT.test(f.name);
  if (!audio && !OK_EXT.test(f.name)) return toast("Xenon reads text, Markdown, CSV, JSON, PDF and audio files");
  if (f.size > (audio ? MAX_AUDIO_BYTES : MAX_TEXT_BYTES)) return toast(`That file is too big (max ${audio ? 40 : 2} MB)`);
  state.file = null; showChip(f.name, audio ? "Listening…" : "Reading…"); syncSend();
  try {
    let text = audio ? await speechToText(f, "file") : /\.pdf$/i.test(f.name) || f.type === "application/pdf" ? await pdfText(f) : await f.text();
    text = text.replace(/\r\n/g, "\n").replace(/\u0000/g, "").trim();
    if (!text) throw new Error(audio ? "No words found in this audio (music without singing?)" : "No readable text in this file");
    if (!audio && (text.match(/�/g) || []).length > text.length * 0.02) throw new Error("This doesn't look like a text file");
    const r = JSON.parse((await (await api(currentModel().space)).predict("/count_tokens", { access_token: await token(), chat_id: state.chatId || "", text, used: state.chats.find((c) => c.id === state.chatId)?.context_tokens ?? 0 })).data[0]);
    if (r.error) throw new Error(r.error);
    state.file = { name: f.name.slice(0, 120), text, tokens: r.tokens, ok: r.tokens <= r.allowed, allowed: r.allowed };
    showChip(state.file.name, state.file.ok ? `${r.tokens.toLocaleString()} tokens` : `Too long: ${r.tokens.toLocaleString()} / ${r.allowed.toLocaleString()} tokens`, !state.file.ok);
  } catch (err) { console.error(err); clearFile(); toast(err.message || "Couldn't read that file"); }
  syncSend();
};
async function pdfText(file) {
  if (!window.pdfjsLib) await new Promise((res, rej) => { const s = document.createElement("script"); s.src = "/vendor/pdf.min.js?v=%%V%%"; s.onload = res; s.onerror = () => rej(new Error("Couldn't load the PDF reader")); document.head.append(s); });
  pdfjsLib.GlobalWorkerOptions.workerSrc = "/vendor/pdf.worker.min.js?v=%%V%%";
  const pdf = await pdfjsLib.getDocument({ data: await file.arrayBuffer(), isEvalSupported: false }).promise; let out = "";
  for (let p = 1; p <= Math.min(pdf.numPages, 60); p++) { const tc = await (await pdf.getPage(p)).getTextContent(); out += tc.items.map((i) => i.str + (i.hasEOL ? "\n" : " ")).join("") + "\n\n"; }
  return out;
}
function showChip(name, sub, bad = false) {
  const row = $("attach-row"); row.replaceChildren(); const c = fileChip(name, sub); if (bad) c.classList.add("bad");
  const x = document.createElement("button"); x.type = "button"; x.className = "chip-x"; x.setAttribute("aria-label", "Remove file"); x.innerHTML = icon("x"); x.onclick = () => { clearFile(); syncSend(); };
  c.append(x); row.append(c); row.hidden = false;
}
function clearFile() { state.file = null; $("attach-row").replaceChildren(); $("attach-row").hidden = true; syncSend(); }

// ---------------------------------------------------------------- voice: speak -> text, and audio files -> text (done on the Xenon server, nothing is saved)
const MAX_AUDIO_SECS = 360;
async function toWav16k(blob) {                                                         // 16 kHz mono: small to send, exactly what the speech model wants
  const ac = new (window.AudioContext || window.webkitAudioContext)(); let audio;
  try { audio = await ac.decodeAudioData(await blob.arrayBuffer()); } catch { throw new Error("Couldn't read that audio"); } finally { ac.close?.(); }
  if (audio.duration > MAX_AUDIO_SECS) throw new Error("That audio is too long (max 6 minutes)");
  const oc = new OfflineAudioContext(1, Math.max(1, Math.ceil(audio.duration * 16000)), 16000), src = oc.createBufferSource();
  src.buffer = audio; src.connect(oc.destination); src.start();
  const f = (await oc.startRendering()).getChannelData(0), n = f.length, buf = new ArrayBuffer(44 + n * 2), v = new DataView(buf);
  const w = (o, t) => { for (let i = 0; i < t.length; i++) v.setUint8(o + i, t.charCodeAt(i)); };
  w(0, "RIFF"); v.setUint32(4, 36 + n * 2, true); w(8, "WAVEfmt "); v.setUint32(16, 16, true); v.setUint16(20, 1, true); v.setUint16(22, 1, true); v.setUint32(24, 16000, true); v.setUint32(28, 32000, true); v.setUint16(32, 2, true); v.setUint16(34, 16, true); w(36, "data"); v.setUint32(40, n * 2, true);
  for (let i = 0; i < n; i++) { const x = Math.max(-1, Math.min(1, f[i])); v.setInt16(44 + i * 2, x < 0 ? x * 0x8000 : x * 0x7fff, true); }
  return await new Promise((res, rej) => { const r = new FileReader(); r.onload = () => res(r.result.split(",")[1]); r.onerror = rej; r.readAsDataURL(new Blob([buf], { type: "audio/wav" })); });
}
async function speechToText(blob, mode = "dictation") {
  const b64 = await toWav16k(blob);
  const r = JSON.parse((await (await api()).predict("/transcribe", { access_token: await token(), b64, mode })).data[0]);
  if (r.error) throw new Error(r.error); return r.text || "";
}
const rec = { on: false, id: 0, stop: () => {} }, BARS = 27;
function endRec() { rec.on = false; queueMicrotask(syncSend); $("composer").classList.remove("recording"); $("composer").style.height = ""; $("rec-bar").hidden = true; $("rec-bar").classList.remove("busy"); $("rec-dot").hidden = true; $("rec-label").textContent = ""; }
function insertText(t) {
  t = t.trim(); if (!t) return toast("Didn't catch anything");
  const v = input.value; input.value = ((v && !/\s$/.test(v) ? v + " " : v) + t).slice(0, 8000);
  input.style.height = "auto"; input.style.height = Math.min(input.scrollHeight, 220) + "px"; input.dispatchEvent(new Event("input")); input.focus(); input.setSelectionRange(input.value.length, input.value.length);
}
async function startRec() {
  if (rec.on || state.generating) return;
  if (!navigator.mediaDevices?.getUserMedia || !window.MediaRecorder) return toast("This browser can't record audio");
  let stream; try { stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true } }); } catch { return toast("Allow the microphone to dictate"); }
  const mime = ["audio/webm;codecs=opus", "audio/mp4", "audio/webm", "audio/ogg;codecs=opus"].find((m) => MediaRecorder.isTypeSupported(m));
  const mr = new MediaRecorder(stream, mime ? { mimeType: mime } : undefined), chunks = [], myId = ++rec.id; let ended = false, raf = 0;
  mr.ondataavailable = (e) => { if (e.data.size) chunks.push(e.data); };
  const ac = new (window.AudioContext || window.webkitAudioContext)(), an = ac.createAnalyser(); an.fftSize = 512; ac.createMediaStreamSource(stream).connect(an);
  const wave = $("wave"); wave.replaceChildren(...Array.from({ length: BARS }, () => document.createElement("i")));
  const bars = [...wave.children], freq = new Uint8Array(an.frequencyBinCount), td = new Float32Array(an.fftSize), cur = new Float32Array(BARS), mid = (BARS - 1) / 2, t0 = performance.now(); let lastClock = 0, floor = null;
  an.smoothingTimeConstant = 0.55;
  const binOf = (d) => 1 + Math.floor(Math.pow(d / (mid + 1), 1.5) * 30);                  // centre bars = low voice, outer bars = higher (log-ish)
  const comp = $("composer"); comp.style.height = comp.offsetHeight + "px"; comp.classList.add("recording");
  rec.on = true; $("rec-bar").hidden = false; $("rec-bar").classList.remove("busy"); $("rec-dot").hidden = true; $("rec-label").textContent = ""; $("rec-time").textContent = "0:00";
  const tick = (now) => {                                                                // every frame: mirrored bars that move for a voice, not for the room
    an.getByteFrequencyData(freq); an.getFloatTimeDomainData(td);
    let pow = 0; for (let k = 0; k < td.length; k++) pow += td[k] * td[k];
    const db = 10 * Math.log10(pow / td.length + 1e-12);
    floor = floor === null ? db : Math.min(-20, Math.max(-90, db < floor ? floor + (db - floor) * 0.25 : floor + 0.008));   // the room's level: down fast, up about 0.5 dB a second
    const gate = Math.min(1, Math.max(0, (db - floor - 6) / 14));                       // 6 dB over the room = still, 20 dB = full
    for (let i = 0; i < BARS; i++) {
      const d = Math.round(Math.abs(i - mid)), lo = binOf(d), hi = Math.max(lo + 1, binOf(d + 1)); let sum = 0; for (let k = lo; k < hi; k++) sum += freq[k];
      let target = Math.min(1, Math.pow(sum / (hi - lo) / 255, 1.1) * 2.1) * gate;
      target = Math.max(target, 0.06);
      cur[i] += (target - cur[i]) * (target > cur[i] ? 0.55 : 0.12);      // quick up, slow down
      bars[i].style.transform = `scaleY(${cur[i].toFixed(3)})`;
    }
    if (now - lastClock > 250) { lastClock = now; const sec = Math.floor((performance.now() - t0) / 1000); $("rec-time").textContent = `${Math.floor(sec / 60)}:${String(sec % 60).padStart(2, "0")}`; if (sec >= MAX_AUDIO_SECS - 3) return finish(true); }
    raf = requestAnimationFrame(tick);
  };
  const finish = (send) => {
    if (ended) return; ended = true; cancelAnimationFrame(raf); stream.getTracks().forEach((t) => t.stop()); ac.close?.();
    mr.onstop = async () => {
      if (!send) return endRec();
      $("rec-bar").classList.add("busy"); $("rec-dot").hidden = false; $("rec-label").textContent = "Transcribing…";
      let text = "", fail = null;
      try { text = await speechToText(new Blob(chunks, { type: mr.mimeType || mime || "audio/webm" })); } catch (err) { fail = err; }
      if (rec.id !== myId) return;                                                       // cancelled while transcribing
      endRec();                                                                          // the text box must be visible again BEFORE it gets text (else its height is measured as 0)
      if (fail) toast(friendly(fail)); else requestAnimationFrame(() => insertText(text));
    };
    if (mr.state !== "inactive") mr.stop(); else mr.onstop();
  };
  rec.stop = (send) => { if (!ended) finish(send); else if (!send) { rec.id++; endRec(); } };       // cancel also works while it is transcribing
  mr.start(250); raf = requestAnimationFrame(tick);
}
$("send").addEventListener("click", (e) => { if ($("send").dataset.mode === "mic") { e.preventDefault(); startRec(); } });
$("talk").onclick = () => toast("Live talk isn't available yet");
$("rec-done").onclick = () => rec.stop(true); $("rec-cancel").onclick = () => rec.stop(false);

// ---------------------------------------------------------------- composer
const input = $("input"); let draftT = 0;
function setGenerating(v) {
  state.generating = v; state.stopping = false; try { window.XenonApp?.generating(v, state.chatId || ""); } catch {}
  syncSend();
}
async function stopGen() {
  if (!state.generating || state.stopping) return; state.stopping = true; const cid = state.chatId;
  for (let i = 0; i < 40 && state.generating; i++) { try { await (await api(state.genSpace)).predict("/stop", { access_token: await token(), chat_id: cid || "" }); } catch {} await new Promise((r) => setTimeout(r, 400)); }
}
const SEND_LABEL = { mic: "Dictate", send: "Send", stop: "Stop" };
function syncSend() {
  const b = $("send"), t = input.value.trim(), f = state.file;
  const on = state.generating || (state.editing ? !state.busy && (!!t || !!state.editing.prefix) : !state.busy && (!!t || !!f) && (!f || f.ok));
  const mic = !on && !state.generating && $("attach-row").hidden && !state.editing && !rec.on;
  const mode = state.generating ? "stop" : mic ? "mic" : "send";
  b.disabled = !on && !mic;
  if (b.dataset.mode !== mode) { b.dataset.mode = b.parentNode.dataset.mode = mode; b.setAttribute("aria-label", SEND_LABEL[mode]); $("talk").tabIndex = mode === "mic" ? 0 : -1; $("talk").setAttribute("aria-hidden", String(mode !== "mic")); }
}
input.addEventListener("input", () => { input.style.height = "auto"; input.style.height = Math.min(input.scrollHeight, 220) + "px"; syncSend(); if (!state.editing && state.user) { clearTimeout(draftT); draftT = setTimeout(() => store(draftKey(), input.value), 300); } });
$("messages").addEventListener("scroll", () => { clearTimeout(spotT); spotT = setTimeout(saveSpot, 250); }, { passive: true });
// keyboard opens -> keep the newest messages in view
let wasBottom = true;
input.addEventListener("focus", () => { wasBottom = nearBottom() || wasBottom; setTimeout(() => { if (wasBottom) $("messages").scrollTo({ top: $("messages").scrollHeight, behavior: "smooth" }); }, 280); });
input.addEventListener("pointerdown", () => { wasBottom = nearBottom(); });
if (window.visualViewport) { let lastH = visualViewport.height; visualViewport.addEventListener("resize", () => { const shrunk = visualViewport.height < lastH; lastH = visualViewport.height; if (shrunk && (wasBottom || nearBottom())) $("messages").scrollTop = $("messages").scrollHeight; }); }
input.addEventListener("keydown", (e) => { if (e.key === "Enter" && !e.shiftKey && matchMedia("(min-width: 960px)").matches) { e.preventDefault(); $("composer").requestSubmit(); } });
const NON_EN = "Xenon only understands English for now. Please write in English.";
function notEnglish(t) {                                                              // mostly letters outside the Latin alphabet (Arabic, Cyrillic, CJK...): he can't read it, so don't send it
  const all = (t.match(/\p{L}/gu) || []).length; if (all < 2) return false;
  return (t.match(/\p{Script=Latin}/gu) || []).length / all < 0.5;
}
$("composer").onsubmit = async (e) => {
  e.preventDefault(); if (state.generating) return stopGen(); const text = input.value.trim();
  if (notEnglish(text)) { toast(NON_EN); return; }
  if (state.editing) { if ((text || state.editing.prefix) && !state.busy) await submitEdit(text); return; }
  if ((!text && !state.file) || state.busy || (state.file && !state.file.ok)) return;
  const sentFile = state.file, content = ((sentFile ? `[File: ${sentFile.name}]\n${sentFile.text}\n[End of file]\n\n` : "") + text).trim();
  state.busy = true;
  const tmp = { role: "user", content };                                            // shown right now, saved a moment later
  input.value = ""; input.style.height = "auto"; clearFile(); store(draftKey(), ""); syncSend();
  state.messages.push(tmp); const userEl = msgEl(tmp, false); userEl.classList.add("enter"); $("messages").querySelectorAll('.act[aria-label="Regenerate"]').forEach((b) => b.remove()); $("messages").append(userEl); $("messages").scrollTop = $("messages").scrollHeight;
  const prep = async () => {
    if (!state.chatId) {
      const { data, error } = await sb.from("chats").insert({ title: shortTitle(text || sentFile.name), model: "xenon-lite" }).select("id,title,status,updated_at,context_tokens").single();
      if (error) throw error; state.chats.unshift(data); state.chatId = data.id; renderChats();
    }
    const { data: msg, error } = await sb.from("messages").insert({ chat_id: state.chatId, role: "user", content }).select("id,role,content").single();
    if (error) throw error;
    tmp.id = msg.id; userEl.replaceWith(msgEl(tmp, false));
  };
  try { await stream(false, prep); }
  catch (err) {                                                                       // could not even save: undo and give the text back
    console.error(err); state.messages = state.messages.filter((m) => m !== tmp); renderMessages(); input.value = text; input.dispatchEvent(new Event("input")); toast("Couldn't send. Check your connection.");
  }
  finally { state.busy = false; syncSend(); }
};
async function regenerate() {
  if (state.busy) return; state.busy = true; syncSend();
  if (state.messages.at(-1)?.role === "assistant") { state.messages.pop(); const last = $("messages").lastElementChild; if (last?.classList.contains("assistant")) last.remove(); }
  try { await stream(true); } finally { state.busy = false; syncSend(); }
}
function startEdit(m) {
  if (state.busy) return;
  const f = m.content.match(FILE_RE);
  state.editing = { m, prefix: f ? f[0] : "" };
  input.value = m.content.slice(state.editing.prefix.length);
  $("edit-row").hidden = false; clearFile(); $("m-file").hidden = true;
  if (f) { showChip(f[1], "attached"); $("attach-row").querySelector(".chip-x").onclick = () => { state.editing.prefix = ""; clearFile(); syncSend(); }; }
  input.dispatchEvent(new Event("input")); input.focus(); input.setSelectionRange(input.value.length, input.value.length);
}
function stopEdit() { state.editing = null; clearFile(); $("edit-row").hidden = true; $("m-file").hidden = false; input.value = ""; input.dispatchEvent(new Event("input")); }
$("edit-cancel").onclick = stopEdit;
async function submitEdit(text) {
  const { m, prefix } = state.editing; const content = (prefix + text).trim(); if (!content) return;
  state.busy = true; syncSend(); stopEdit();
  const i = state.messages.findIndex((x) => x.id === m.id); state.messages = state.messages.slice(0, i + 1); state.messages[i].content = content; renderMessages();
  const fm = prefix.match(FILE_RE), titleSrc = text || (fm && fm[1]) || "New chat";
  const prep = async () => {
    const up = await sb.from("messages").update({ content }).eq("id", m.id); if (up.error) throw up.error;
    if (i === 0) { const t = shortTitle(titleSrc), r2 = await sb.from("chats").update({ title: t }).eq("id", state.chatId); if (!r2.error) { const ch = state.chats.find((x) => x.id === state.chatId); if (ch) { ch.title = t; renderChats(); store(ck("chats"), state.chats); } } }
    const del = await sb.from("messages").delete().eq("chat_id", state.chatId).gt("id", m.id); if (del.error) throw del.error;
  };
  try { await stream(true, prep); }
  catch (err) { console.error(err); toast("Edit failed"); if (state.chatId) openChat(state.chatId); }
  finally { state.busy = false; syncSend(); }
}
// a quiet ask for support, after the 3rd and the 15th message of a chat. It lives only on the page (never saved, never sent to the model), goes away on the next send, and "Not now" silences it for good.
const SUPPORT_URL = "https://ko-fi.com/haytham_idk", supportShown = new Set();
function maybeSupport(box, chatId) {
  try {
    if (store("xenon.support") === "off") return;
    const n = state.messages.filter((x) => x.role === "user").length, key = chatId + ":" + n;
    if ((n !== 3 && n !== 15) || supportShown.has(key)) return; supportShown.add(key);
    const d = document.createElement("div"); d.className = "support-note enter";
    d.innerHTML = `<p>Xenon is a one-person project running on free compute. Any support helps it grow.</p><div class="support-row"><a class="btn small primary" href="${SUPPORT_URL}" target="_blank" rel="noopener">Support Xenon</a><button type="button" class="text-btn" data-no>Not now</button></div>`;
    d.querySelector("a").onclick = () => store("xenon.support", "off");
    d.querySelector("[data-no]").onclick = () => { store("xenon.support", "off"); d.remove(); };
    box.appendChild(d); if (box.scrollHeight - box.scrollTop - box.clientHeight < 400) requestAnimationFrame(() => { box.scrollTop = box.scrollHeight; });
  } catch {}
}
async function stream(regen, prep) { document.querySelectorAll(".support-note").forEach((n) => n.remove()); setGenerating(true); try { return await streamInner(regen, prep); } finally { setGenerating(false); } }
const WAIT = `<span class="wait"><span class="thinking"><i></i></span><span class="s-label" hidden></span></span>`;
// every pulsing dot uses the same clock, so a dot that is re-created (waiting -> thinking -> typing) carries on in the same beat instead of starting over
function syncDots(root) { try { for (const a of root.getAnimations({ subtree: true })) if (a.animationName === "blink" && a.startTime !== 0) a.startTime = 0; } catch {} }
const SPACE_URL = "https://haythamuwu-nano.hf.space";
const pad2 = (n) => String(n).padStart(2, "0");
function clockString() {                                                              // "Fri 27 Nov 2026, 11:20 AM": the same shape the model was trained on
  const d = new Date(), p = Object.fromEntries(new Intl.DateTimeFormat("en-US", { weekday: "short", month: "short", year: "numeric", hour: "2-digit", minute: "2-digit", hour12: true }).formatToParts(d).map((x) => [x.type, x.value]));
  return `${p.weekday} ${pad2(d.getDate())} ${p.month} ${p.year}, ${p.hour}:${p.minute} ${p.dayPeriod}`;
}
let geoPlace = "";                                                                     // approximate place from our own Cloudflare worker (country, city), kept in memory only
fetch("/geo", { cache: "no-store" }).then((r) => (r.ok ? r.json() : null)).then((g) => { if (g && g.country) { let n = g.country; try { n = new Intl.DisplayNames(["en"], { type: "region" }).of(g.country) || n; } catch {} geoPlace = g.city ? `${g.city}, ${n}` : n; } }).catch(() => {});
const chatExtras = () => { const m = currentModel(); state.genSpace = m.space || undefined; return { ...(m.levels && m.levels.length ? { thinking: curLevel(m) } : {}), ...(m.space ? { space: m.space } : {}), now: clockString(), tz: Intl.DateTimeFormat().resolvedOptions().timeZone || "", place: geoPlace }; };
async function* chatEvents(body0) {
  const { space: sp, ...body } = body0;                                                     // one streamed request to the server (a plain-text body = no browser pre-check round trip)
  let r; try { r = await fetch((sp || SPACE_URL) + "/api/chat", { method: "POST", headers: { "Content-Type": "text/plain" }, body: JSON.stringify(body) }); } catch { r = null; }
  if (!r || r.status === 404 || r.status === 405 || !r.body) {                         // older server: the slower Gradio way
    const job = (await api(sp)).submit("/chat", body);
    for await (const ev of job) { if (ev.type === "status" && ev.stage === "error") throw new Error(ev.message || "Something went wrong."); if (ev.type === "data") yield JSON.parse(ev.data[0]); }
    return;
  }
  if (!r.ok) throw new Error("Something went wrong. Try again.");
  const rd = r.body.getReader(), dec = new TextDecoder(); let buf = "";
  try {
    for (;;) {
      const { done, value } = await rd.read(); if (done) break;
      buf += dec.decode(value, { stream: true }); let i;
      while ((i = buf.indexOf("\n\n")) >= 0) { const chunk = buf.slice(0, i); buf = buf.slice(i + 2); if (chunk.startsWith("data: ")) yield JSON.parse(chunk.slice(6)); }
    }
  } finally { try { rd.cancel(); } catch {} }
}
async function streamInner(regen, prep) {
  const s = settings(), box = $("messages");
  const m = { role: "assistant", content: "" }; state.messages.push(m);
  const el = msgEl(m, false); el._m = m; el.classList.add("enter"); box.append(el);
  const textEl = el.querySelector(".text"), meta = el.querySelector(".meta"); meta.replaceChildren();
  textEl.hidden = false; textEl.innerHTML = WAIT; syncDots(textEl);
  let t0 = 0, thinkSecs = 0, pending = false, finished = false, lastPhase = -1;
  const paint = () => {                                                               // at most one redraw per screen frame (the model can send 150+ tokens a second)
    pending = false; if (finished) return;
    const near = box.scrollHeight - box.scrollTop - box.clientHeight < 140, sp = splitThink(m.content, true);
    if (sp.think && !thinkSecs && sp.done && sp.answer) thinkSecs = (performance.now() - t0) / 1000;
    renderAssistant(el, m.content, true, thinkSecs || (performance.now() - t0) / 1000); textEl.classList.add("caret"); if (near) box.scrollTop = box.scrollHeight;
    const phase = (sp.think ? 1 : 0) + (sp.answer ? 2 : 0); if (phase !== lastPhase) { lastPhase = phase; syncDots(el); }
  };
  box.scrollTop = box.scrollHeight;
  if (prep) { try { await prep(); } catch (err) { state.messages.pop(); el.remove(); throw err; } }
  const chatId = state.chatId;
  let finalized = false;
  const finalize = () => {
    if (finalized) return; finalized = true;
    const follow = box.scrollHeight - box.scrollTop - box.clientHeight < 260; finished = true; textEl.classList.remove("caret"); if (!thinkSecs && splitThink(m.content).think) thinkSecs = (performance.now() - t0) / 1000; m.think_secs = thinkSecs || null; renderAssistant(el, m.content, false, m.think_secs, m.search); fillMeta(meta, m, true);
    if (follow) { const down = () => { if (box.scrollHeight - box.scrollTop - box.clientHeight < 600) box.scrollTop = box.scrollHeight; }; down(); requestAnimationFrame(down); setTimeout(down, 420); }
    const prev = box.querySelectorAll(".msg.assistant"); if (prev.length > 1) { const p = prev[prev.length - 2]; p.querySelector('.act[aria-label="Regenerate"]')?.remove(); }
    const c = state.chats.find((x) => x.id === chatId); if (c) { c.updated_at = new Date().toISOString(); state.chats = [c, ...state.chats.filter((x) => x !== c)]; renderChats(); store(ck("chats"), state.chats); }
    cacheMsgs(); saveSpot(); maybeSupport(box, chatId);
    if (window.XenonApp) { try { const inChat = document.visibilityState === "visible" && state.chatId === chatId; const ans = splitThink(m.content).answer || m.content; window.XenonApp.notifyReply(chatId, state.chats.find((x) => x.id === chatId)?.title || "Xenon", ans.replace(/\s+/g, " ").trim().slice(0, 280), inChat); } catch {} }
  };
  try {
    const withSearch = new Set(state.messages.filter((x) => x !== m && x.role === "assistant" && x.search).slice(-2));       // the page already has the chat: send it, so the server needn't fetch it from the far-away database
    const history = JSON.stringify(state.messages.filter((x) => x !== m && x.content).map((x) => ({ role: x.role, content: x.content, ...(withSearch.has(x) ? { search: { query: x.search.query, results: (x.search.results || []).map(({ domain, title, snippet, url }) => ({ domain, title, snippet, url })) } } : {}) })));
    for await (const msg of chatEvents({ access_token: await token(), chat_id: chatId, regenerate: regen, model: currentModel().id, temperature: s.temperature, top_p: s.top_p, max_reply: Math.max(s.max_reply, currentModel().maxReply || 0), web: false, history, ...chatExtras() })) {
      if (msg.t === "delta") {
        if (!t0) t0 = performance.now();
        m.content += msg.v;
        if (!pending) { pending = true; requestAnimationFrame(paint); }
      } else if (msg.t === "status") {
        if (!textEl.querySelector(".wait")) { textEl.innerHTML = WAIT; syncDots(textEl); }
        const lab = textEl.querySelector(".s-label");                                 // the dot stays where it is and keeps beating; only the words beside it change
        if (msg.v) { textEl.classList.remove("caret"); if (lab.hidden) { lab.hidden = false; lab.classList.remove("in"); void lab.offsetWidth; lab.classList.add("in"); } lab.textContent = msg.v; }
        else { m.content = ""; lab.hidden = true; }
      } else if (msg.t === "done") { finished = true; if (msg.search) m.search = msg.search; Object.assign(m, { ...(msg.id ? { id: msg.id } : {}), tokens: msg.tokens, tok_per_sec: msg.tps, content: (msg.final ?? m.content).trim() || "…" }); if (msg.final != null) renderAssistant(el, m.content = msg.final, false, thinkSecs); if (state.chatId === chatId) setFull(!!msg.full); const c = state.chats.find((x) => x.id === chatId); if (c) c.context_tokens = msg.context; finalize(); setGenerating(false); }
      else if (msg.t === "saved") { if (msg.id) { m.id = msg.id; cacheMsgs(); } else toast("Couldn't save that reply"); }
      else if (msg.t === "stopped") { finished = true; state.messages.pop(); el.remove(); return; }
      else if (msg.t === "full") { finished = true; state.messages.pop(); el.remove(); setFull(true); return; }
      else if (msg.t === "error") throw new Error(msg.v);
    }
  } catch (err) {
    finished = true; console.error(err); state.messages.pop(); textEl.classList.remove("caret");
    textEl.innerHTML = `<span class="err">${esc(friendly(err))}</span>`;
    meta.replaceChildren(actBtn("redo", "Retry", () => { el.remove(); regenerate(); })); return;
  }
  finalize();
}
$("full-new").onclick = newChat; $("new-chat").onclick = newChat; $("top-new").onclick = newChat;

// ---------------------------------------------------------------- drawer
let sideT = 0;
function openSide() { const sd = $("sidebar"); if (sd.classList.contains("open")) return; sd.classList.add("open", "entering"); $("scrim").classList.add("show"); clearTimeout(sideT); sideT = setTimeout(() => sd.classList.remove("entering"), 700); requestAnimationFrame(sideFade); }
function closeSide() { $("sidebar").classList.remove("open"); $("scrim").classList.remove("show"); }
$("open-side").onclick = openSide; $("scrim").onclick = closeSide;

// ---------------------------------------------------------------- installable app: phone-side cache
if ("serviceWorker" in navigator && location.protocol === "https:") navigator.serviceWorker.register("/sw.js", { updateViaCache: "none" }).then((r) => r.update().catch(() => {})).catch(() => {});
// a page that stays in memory (the app returns to the same page after you leave it) never sees a new version by itself: on coming back, compare this build with the live one and reload if you are idle
const BUILD = "%%V%%"; let lastBuildCheck = 0;
async function checkBuild() {
  if (Date.now() - lastBuildCheck < 20000) return; lastBuildCheck = Date.now();
  try {
    const html = await (await fetch("/app", { cache: "no-store" })).text(), live = (html.match(/app\.js\?v=([a-z0-9]+)/) || [])[1];
    if (!live || live === BUILD) return;
    const idle = !state.busy && !state.generating && !input.value.trim() && !state.file && $("rec-bar").hidden && !document.querySelector("dialog[open]");
    if (idle) { try { (await caches.keys()).forEach((k) => k.startsWith("xenonlm-") && caches.delete(k)); } catch {} location.reload(); } else lastBuildCheck = Date.now() - 12000;
  } catch {}
}
document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible") checkBuild(); });
addEventListener("pageshow", (e) => { if (e.persisted) checkBuild(); });
setTimeout(checkBuild, 4000);

// ---------------------------------------------------------------- boot
(async () => {
  const su = storedUser(); if (su) enter(su);                                          // open instantly from the saved copy, check the login in the background
  const { data } = await sb.auth.getSession();
  if (data.session) enter(data.session.user); else if (!storedUser()) leave(); else netBanner(offlineMsg());
})();


// Android app: the back button asks the page to close its top-most panel first (true = handled)
window.__xenonBack = () => {
  const dlg = document.querySelector("dialog[open]"); if (dlg) { closeDlg(dlg); return true; }
  if (!$("plus-menu").hidden || !$("row-menu").hidden || !$("model-menu").hidden) { closeMenus(); return true; }
  if ($("sidebar").classList.contains("open")) { closeSide(); return true; }
  if (rec.on) { rec.stop(false); return true; }
  if (state.editing) { stopEdit(); return true; }
  return false;
};

// activity clock: any touch, key, scroll or reply counts as "using the app"; coming back after 10+ idle minutes starts a fresh chat
["pointerdown", "keydown"].forEach((ev) => addEventListener(ev, () => touch(), { passive: true, capture: true }));
$("messages").addEventListener("scroll", () => touch(), { passive: true });
function backFromAway() {
  const idle = Date.now() - (store("xenon.active") || 0) > IDLE_MS;
  if (idle && state.user && !state.busy && !state.generating && !state.editing && !rec.on && (state.chatId || state.messages.length)) newChat();
  touch(true);
}
document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible") backFromAway(); else touch(true); });
addEventListener("pageshow", backFromAway); addEventListener("focus", () => { if (Date.now() - (store("xenon.active") || 0) > IDLE_MS) backFromAway(); });

// ---------------------------------------------------------------- Android app: settings, in-app updates, notifications
const NA = window.XenonApp || null;                                                    // exists only inside the XenonLM Android app
let upd = { state: "idle", progress: 0 }, updAsked = false;
function paintUpdate() {
  $("upd-dot").hidden = upd.state !== "available";
  const text = { checking: "Checking for updates…", uptodate: "You have the latest version", available: `Version ${upd.latest} is ready`, downloading: `Downloading… ${upd.progress}%`, installing: upd.message || "Installing…", error: upd.message || "Couldn't check for updates", idle: "" }[upd.state] ?? "";
  $("upd-text").textContent = text;
  const b = $("upd-btn"); b.hidden = !["available", "error", "uptodate"].includes(upd.state); b.textContent = upd.state === "available" ? "Update" : "Check again";
  $("upd-bar").hidden = upd.state !== "downloading"; $("upd-fill").style.width = Math.max(0, upd.progress || 0) + "%";
}
window.__xenonUpdateState = (st) => { upd = st; paintUpdate(); };
$("open-profile").onclick = () => {
  closeSide(); $("name-input").value = state.profile?.display_name || ""; $("pfp-preview").src = avatarUrl(state.profile?.avatar_path); $("pfp-menu").hidden = true;
  $("set-app").hidden = !NA;
  if (NA) {
    try { const i = JSON.parse(NA.info()); $("set-ver").textContent = i.versionName; $("set-notif").setAttribute("aria-checked", String(!!i.notifications)); } catch {}
    paintUpdate(); if (upd.state === "idle") NA.checkUpdate();
  }
  $("settings-dlg").showModal();
};
$("upd-btn").onclick = () => { if (!NA) return; if (upd.state === "available") NA.installUpdate(); else NA.checkUpdate(); };
$("set-notif").onclick = () => { if (!NA) return; const on = $("set-notif").getAttribute("aria-checked") !== "true"; $("set-notif").setAttribute("aria-checked", String(on)); NA.setNotifications(on); };
if (NA) setTimeout(() => { if (!updAsked) { updAsked = true; try { NA.checkUpdate(); } catch {} } }, 4000);        // look for a new version once per launch
// tapping a "Xenon replied" notification opens that chat
let pendingOpen = null;
function applyPendingOpen() {
  if (!pendingOpen || !state.user || !state.chatsLoaded || state.busy) return;
  const id = pendingOpen; pendingOpen = null;
  if (state.chats.some((c) => c.id === id)) openChat(id);
}
window.__xenonOpenChat = (id) => { pendingOpen = id; touch(true); applyPendingOpen(); setTimeout(applyPendingOpen, 1500); setTimeout(applyPendingOpen, 4000); };

// the message box floats over the chat: tell the chat how tall it is (so the last message never hides behind it)
{ const dock = document.querySelector(".dock"); if (dock && window.ResizeObserver) new ResizeObserver(() => document.documentElement.style.setProperty("--dock-h", dock.offsetHeight + "px")).observe(dock); }
