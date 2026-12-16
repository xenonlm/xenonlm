// xenonlm.com: Cloudflare serves the whole site (static files). The AI runs on the Hugging Face Space; the browser talks to it directly.
// Content Security Policy: only our own scripts run (a pasted <script> or injected markup can't execute), only our own servers can be contacted.
// To switch it off in an emergency without touching anything else, change CSP_MODE to "Content-Security-Policy-Report-Only".
const SUPA = "https://vcbqvwgjkjxekfvbrfpr.supabase.co";
const CSP_MODE = "Content-Security-Policy";
const CSP = [
  "default-src 'self'", "script-src 'self'", "style-src 'self'",
  `img-src 'self' data: blob: ${SUPA}`, "font-src 'self'", `connect-src 'self' ${SUPA} wss://vcbqvwgjkjxekfvbrfpr.supabase.co https://haythamuwu-nano.hf.space wss://haythamuwu-nano.hf.space https://huggingface.co`,
  "media-src 'self' blob:", "frame-src 'self'", "worker-src 'self' blob:", "manifest-src 'self'", "object-src 'none'", "base-uri 'none'", "form-action 'self'", "frame-ancestors 'none'",
].join("; ");

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.hostname === "www.xenonlm.com") return Response.redirect("https://xenonlm.com" + url.pathname + url.search, 301);
    if (request.method !== "GET" && request.method !== "HEAD") return new Response("Method not allowed", { status: 405 });
    if (url.pathname === "/geo") {                                                                              // coarse place of the visitor (country, city) from Cloudflare, never stored or logged; used for "weather here" style questions
      const c = request.cf || {};
      return new Response(JSON.stringify({ country: c.country || null, city: c.city || null, region: c.region || null, tz: c.timezone || null }), { headers: { "Content-Type": "application/json", "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff" } });
    }
    const res = await env.ASSETS.fetch(request);
    const h = new Headers(res.headers);
    if (url.pathname === "/preview-frame") {                                                                    // the code preview page: runs only inside a sandboxed frame of our own pages, no network at all
      h.set("Cache-Control", "no-cache"); h.set("X-Content-Type-Options", "nosniff"); h.set("Referrer-Policy", "no-referrer");
      h.set("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob: https:; font-src data:; media-src data: blob:; connect-src 'none'; form-action 'none'; base-uri 'none'; frame-src 'none'; frame-ancestors 'self'");
      h.delete("X-Frame-Options"); return new Response(res.body, { status: res.status, headers: h });
    }
    const long = url.searchParams.has("v") || /\.(png|jpg)$/.test(url.pathname) || url.pathname.startsWith("/vendor/");
    h.set("Cache-Control", long ? "public, max-age=31536000, immutable" : "no-cache");
    h.set("X-Content-Type-Options", "nosniff"); h.set("Referrer-Policy", "strict-origin-when-cross-origin");
    h.set(CSP_MODE, CSP);
    h.set("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
    h.set("X-Frame-Options", "DENY"); h.set("Cross-Origin-Opener-Policy", "same-origin");
    h.set("Permissions-Policy", "microphone=(self), camera=(), geolocation=(), payment=(), usb=(), bluetooth=(), serial=()");
    if (url.pathname === "/feedback" || url.pathname === "/feedback.html") { h.set("X-Robots-Tag", "noindex, nofollow"); h.set("Cache-Control", "no-store"); h.set("Referrer-Policy", "no-referrer"); }      // the owner-only feedback reader
    if (url.pathname === "/llms.txt") h.set("X-Robots-Tag", "noindex");                                          // for AI tools to read, not a page for search results
    if (url.pathname === "/sw.js") h.set("Service-Worker-Allowed", "/");
    return new Response(res.body, { status: res.status, headers: h });
  },
};
