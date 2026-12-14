// XenonLM service worker: the app shell loads from the phone (instant), everything live (chat, login, database) always goes to the network.
const CACHE = "xenonlm-%%V%%";
const SHELL = ["/", "/app", "/site.css?v=%%V%%", "/landing.js?v=%%V%%", "/style.css?v=%%V%%", "/app.js?v=%%V%%", "/vendor/supabase.js?v=%%V%%", "/vendor/gradio-client.js?v=%%V%%", "/manifest.webmanifest?v=%%V%%",
  "/xenon-32.png?v=%%V%%", "/xenon-180.png?v=%%V%%", "/xenon-192.png?v=%%V%%", "/xenon-512.png?v=%%V%%"];
self.addEventListener("install", (e) => { e.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting())); });
self.addEventListener("activate", (e) => { e.waitUntil(caches.keys().then((ks) => Promise.all(ks.filter((k) => k !== CACHE).map((k) => caches.delete(k)))).then(() => self.clients.claim())); });
self.addEventListener("fetch", (e) => {
  const req = e.request, url = new URL(req.url);
  if (req.method !== "GET" || url.origin !== self.location.origin) return;
  if (url.pathname.endsWith(".apk")) return;                                                // downloads go straight to the browser                 // never touch Supabase / the model API
  if (req.mode === "navigate") {                                                            // page: network first (3 s), phone copy as the fallback
    e.respondWith((async () => {
      const cache = await caches.open(CACHE), key = url.pathname;                            // each page ("/", "/app", "/privacy") is kept under its own path
      try { const ctl = new AbortController(); const t = setTimeout(() => ctl.abort(), 4000); const r = await fetch(req, { signal: ctl.signal }); clearTimeout(t); if (r.ok) { cache.put(key, r.clone()); return r; } } catch {}
      return (await cache.match(key)) || fetch(req);
    })());
    return;
  }
  if (url.pathname === "/privacy.json") {
    e.respondWith(fetch(req).then((r) => { if (r.ok) { const c = r.clone(); caches.open(CACHE).then((k) => k.put(url.pathname, c)); } return r; }).catch(() => caches.match(url.pathname).then((hit) => hit || Response.error())));
    return;
  }
  if (url.searchParams.has("v") || url.pathname.startsWith("/vendor/") || /\.(png|jpg)$/.test(url.pathname)) {   // versioned files never change: cache first
    e.respondWith(caches.match(req).then((hit) => hit || fetch(req).then((r) => { if (r.ok) caches.open(CACHE).then((c) => c.put(req, r.clone())); return r; })));
  }
});
