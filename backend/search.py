"""Web search for XenonLM: Tavily + a source policy (sources.json) + an exact clock for time/date questions.
The model only ever sees results returned here; the browser only ever gets domains/links from here (never from model text)."""
import json, os, re, threading, time, collections
from datetime import datetime
from urllib.parse import urlparse

HERE = os.path.dirname(os.path.abspath(__file__))
POLICY = json.load(open(os.path.join(HERE, "sources.json")))
PREFER = set(POLICY["prefer"]); BLOCK = set(POLICY["block"]); MAXR = int(POLICY.get("max_results", 4))
TAVILY_KEY = os.environ.get("TAVILY_API_KEY", "")
ENABLED = bool(TAVILY_KEY)
PER_HOUR = 20                  # searches per person per hour
PER_DAY = 15                   # ... and per day
WEEK_CAP = 180                 # all people together per rolling week; the Tavily plan allows 200 a week, keep some spare
_hits = collections.defaultdict(collections.deque); _days = collections.defaultdict(collections.deque); _week = collections.deque(); _cache = {}; _lock = threading.Lock()
_TWO = {"co.uk", "gov.uk", "ac.uk", "org.uk", "com.au", "gov.au", "gov.om", "co.jp", "co.in"}

def domain_of(url: str) -> str:
    h = (urlparse(url).hostname or "").lower().removeprefix("www.")
    p = h.split(".")
    return ".".join(p[-3:]) if len(p) >= 3 and ".".join(p[-2:]) in _TWO else ".".join(p[-2:]) if len(p) >= 2 else h

def _clean(s: str) -> str:
    s = re.sub(r"<\|[^|>]*\|>|</?(search|think|web)>", " ", s or "")          # no control tokens/tags from the web
    return re.sub(r"\s+", " ", s).strip()

def _allowed(d: str, url: str) -> bool:
    if d in BLOCK or any(d.endswith("." + b) for b in BLOCK): return False
    host = (urlparse(url).hostname or "").lower()
    return not any(w in host for w in POLICY.get("block_words", []) if d not in PREFER)

def _rank(d: str) -> int:
    return 0 if d in PREFER or any(d.endswith(t) for t in POLICY.get("prefer_tlds", [])) else 1

def rate_ok(uid: str) -> bool:
    now = time.time()
    with _lock:
        for d, age in ((_hits, 3600), (_days, 86400)):        # forget people not seen for a while, so these tables do not grow forever
            if len(d) > 2000:
                for k in [k for k, q in list(d.items()) if not q or now - q[-1] > age]: d.pop(k, None)
        q = _hits[uid]; dq = _days[uid]
        while q and now - q[0] > 3600: q.popleft()
        while dq and now - dq[0] > 86400: dq.popleft()
        while _week and now - _week[0] > 7 * 86400: _week.popleft()
        if len(q) >= PER_HOUR or len(dq) >= PER_DAY or len(_week) >= WEEK_CAP: return False
        q.append(now); dq.append(now); _week.append(now); return True

# ---------------------------------------------------------------- exact clock (time/date questions)
_TZ = None
def _tz_table():
    global _TZ
    if _TZ is not None: return _TZ
    _TZ = {}
    try:
        import geonamescache
        gc = geonamescache.GeonamesCache(); best = {}
        for c in gc.get_cities().values():
            n = c["name"].lower()
            if n not in best or c["population"] > best[n][1]: best[n] = (c["timezone"], c["population"])
        _TZ.update({k: v[0] for k, v in best.items()})
        caps = {co["name"].lower(): co["capital"].lower() for co in gc.get_countries().values()}
        for name, cap in caps.items():
            if cap in _TZ and name not in _TZ: _TZ[name] = _TZ[cap]
        _TZ.update({"uae": _TZ.get("abu dhabi", _TZ.get("dubai")), "usa": _TZ.get("washington", "America/New_York"), "uk": _TZ.get("london"), "oman": _TZ.get("muscat", "Asia/Muscat")})
    except Exception as e:
        print("clock table unavailable:", repr(e), flush=True)
        _TZ.update({"muscat": "Asia/Muscat", "oman": "Asia/Muscat", "dubai": "Asia/Dubai", "cairo": "Africa/Cairo", "london": "Europe/London", "tokyo": "Asia/Tokyo", "new york": "America/New_York"})
    return _TZ

_CLOCK_Q = re.compile(r"^(?:current\s+)?(time|date|day)\s+(?:in|at|for)\s+(.+)$", re.I)
def clock_result(query: str):
    m = _CLOCK_Q.match(query.strip().rstrip("?."))
    if not m: return None
    place = re.sub(r"[^a-z .'-]", "", m.group(2).lower()).strip(); tz = _tz_table().get(place)
    if not tz: return None
    from zoneinfo import ZoneInfo
    now = datetime.now(ZoneInfo(tz)); t = now.strftime("%I:%M %p").lstrip("0")
    txt = f"It is {t} on {now.strftime('%A')}, {now.day} {now.strftime('%B %Y')} in {m.group(2).strip().title()}."
    return [{"domain": "xenonlm.com", "title": f"Current time in {m.group(2).strip().title()}", "snippet": txt, "url": "https://xenonlm.com"}]

# ---------------------------------------------------------------- turn raw Tavily results into what the model sees
_STOP = set("the a an of in on at to for is are was were what whats who how when where which latest current now today new this that and or with about".split())
def clean_snippet(text: str, query: str = "", limit: int = 320) -> str:
    """Strip web debris (markdown, menus, image tags, urls, 'See more' lines), keep the sentences that answer the query."""
    t = _clean(text)
    t = re.sub(r"!?\[([^\]]*)\]\([^)]*\)", r"\1", t)                 # [text](url) -> text
    t = re.sub(r"https?://\S+|www\.\S+", " ", t)
    t = re.sub(r"\bImage \d+:[^.#|]*", " ", t)
    t = re.sub(r"(?:^|\s)#{1,6}\s*", " ", t)                          # markdown headings
    t = re.sub(r"[|*_`>]{1,}", " ", t)
    t = re.sub(r"\[\s*\.\.\.\s*\]|\.{3,}|…", ". ", t)
    t = re.sub(r"\b(?:See more|Read more|Click here|Sign up|Subscribe|Advertisement|Skip to (?:main )?content)\b[^.]*\.?", " ", t, flags=re.I)
    t = re.sub(r"\s+", " ", t).strip()
    junk = re.compile(r"(donat|fundrais|support our|newsroom|cookie|privacy policy|terms of use|subscribe|newsletter|sign in|log in|all rights reserved|AP Photo|Getty Images|photo:|copyright|follow us|download the app|accept all)", re.I)
    sents = [x.strip() for x in re.split(r"(?<=[.!?])\s+(?=[A-Z0-9\"'])", t) if len(x.strip()) > 18 and not junk.search(x)]
    if not sents: return t[:limit].rsplit(" ", 1)[0] if len(t) > limit else t
    q = {w for w in re.findall(r"[a-z0-9]+", query.lower()) if w not in _STOP and len(w) > 2}
    seen_s = set(); scored = []
    for i, x in enumerate(sents):
        k = x.lower()[:60]
        if k in seen_s: continue
        seen_s.add(k); words = set(re.findall(r"[a-z0-9]+", x.lower()))
        scored.append((len(q & words) * 2 + (1 if re.search(r"\d", x) else 0) - i * 0.15, i, x))
    keep, tot = [], 0
    for sc, i, x in sorted(scored, key=lambda z: -z[0]):
        if tot + len(x) + 1 > limit and keep: continue
        if len(x) > limit: x = x[:limit].rsplit(" ", 1)[0]
        keep.append((i, x)); tot += len(x) + 1
        if tot >= limit * 0.8: break
    return " ".join(x for _, x in sorted(keep))

NEWSY = re.compile(r"\b(news|latest|recent|recently|updates?|developments?|headlines|breaking|happening|new)\b", re.I)
_MON = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
def fmt_date(s):
    """Tavily news 'published_date' (RFC-822 or ISO) -> '23 Nov 2026' (empty if unknown)."""
    if not s: return ""
    m = re.search(r"(\d{1,2}) ([A-Z][a-z]{2}) (\d{4})", s)
    if m: return f"{int(m.group(1))} {m.group(2)} {m.group(3)}"
    m = re.match(r"(\d{4})-(\d{2})-(\d{2})", s)
    return f"{int(m.group(3))} {_MON[int(m.group(2)) - 1]} {m.group(1)}" if m else ""

def process_raw(raw, query: str = ""):
    """raw Tavily results -> [{domain,title,snippet,url}] filtered by source policy, ranked, cleaned, trimmed (used by the server AND the training-data builder)."""
    out = []; seen = set()
    for x in raw:
        d = domain_of(x.get("url", ""))
        if not d or d in seen or not _allowed(d, x.get("url", "")): continue
        sn = clean_snippet(x.get("content") or x.get("snippet") or "", query)
        if len(sn) < 25: continue
        seen.add(d); out.append((_rank(d), -float(x.get("score") or 0), {"domain": d, "title": (clean_snippet(x.get("title") or "", "", 90)[:90] + (f" ({fmt_date(x.get('published_date'))})" if fmt_date(x.get("published_date")) else "")), "snippet": sn, "url": x.get("url", "")}))
    out.sort(key=lambda t: (t[0], t[1]))
    return [t[2] for t in out[:MAXR]]

# ---------------------------------------------------------------- Tavily
# ---------------------------------------------------------------- link safety: every link shown to the user is checked first (https only, sane host, not flagged as malware/phishing)
_SAFE = {}                                                   # host -> (checked at, ok)
_SHORT = {"bit.ly", "t.co", "tinyurl.com", "goo.gl", "ow.ly", "is.gd", "buff.ly", "rebrand.ly", "cutt.ly", "shorturl.at", "t.ly", "rb.gy"}
_BAD_TLD = {"zip", "mov", "tk", "ml", "ga", "cf", "gq", "top", "click", "country", "kim", "work"}
_IPV4 = re.compile(r"^\d{1,3}(\.\d{1,3}){3}$")
def _host_ok(h: str) -> bool:
    if not h or len(h) > 253 or "." not in h or _IPV4.match(h) or ":" in h: return False         # no IP addresses, no bare names
    if any(p.startswith("xn--") for p in h.split(".")): return False                              # look-alike (punycode) domains
    if h.rsplit(".", 1)[-1] in _BAD_TLD or h in _SHORT or domain_of("https://" + h) in _SHORT: return False
    return bool(re.fullmatch(r"[a-z0-9.-]+", h))
def _dns_clean(h: str) -> bool:
    """Cloudflare's malware/phishing-filtering resolver answers 0.0.0.0 for known-bad hosts. If it can't be reached we fall back to the host checks above."""
    import httpx
    try:
        r = httpx.get("https://security.cloudflare-dns.com/dns-query", params={"name": h, "type": "A"}, headers={"accept": "application/dns-json"}, timeout=2.5)
        j = r.json()
        return not any(a.get("data") == "0.0.0.0" for a in j.get("Answer", []))
    except Exception as e:
        print("link check unavailable:", repr(e)[:100], flush=True); return True
def url_safe(url: str) -> bool:
    try: u = urlparse(url or "")
    except Exception: return False
    if u.scheme != "https" or not u.hostname or u.username or u.password: return False
    h = u.hostname.lower().rstrip(".")
    if not _host_ok(h): return False
    hit = _SAFE.get(h)
    if hit and time.time() - hit[0] < 6 * 3600: return hit[1]
    ok = _dns_clean(h)
    with _lock:
        if len(_SAFE) > 5000: _SAFE.clear()
        _SAFE[h] = (time.time(), ok)
    return ok

def web_search(uid: str, query: str):
    """-> (results, error). results = [{domain,title,snippet,url}] already filtered, ranked, trimmed."""
    query = _clean(query)[:200]
    if not query: return [], "empty query"
    c = clock_result(query)
    if c: return c, None
    if not ENABLED: return [], "search unavailable"
    key = query.lower()
    with _lock:
        hit = _cache.get(key)
        if hit and time.time() - hit[0] < 600: return hit[1], None
    if not rate_ok(uid): return [], "search limit reached"
    import httpx
    try:
        body = {"query": query, "max_results": 10, "search_depth": "basic", "include_answer": False, "exclude_domains": sorted(BLOCK)[:60]}
        raw = []
        if NEWSY.search(query):                                   # news-like: recent articles only, with their dates
            r = httpx.post("https://api.tavily.com/search", headers={"Authorization": f"Bearer {TAVILY_KEY}"}, timeout=8, json=dict(body, topic="news", days=90))
            r.raise_for_status(); raw = r.json().get("results", [])
        if sum(relevant(r, query) for r in process_raw(raw, query)) < 2:   # nothing recent AND on-topic: normal search (undated pages)
            r = httpx.post("https://api.tavily.com/search", headers={"Authorization": f"Bearer {TAVILY_KEY}"}, timeout=8, json=body)
            r.raise_for_status(); raw = r.json().get("results", [])
    except Exception as e:
        print("tavily error:", repr(e)[:200], flush=True); return [], "search unavailable"
    res = process_raw(raw, query)
    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(max(1, len(res))) as ex: oks = list(ex.map(lambda r: url_safe(r.get("url", "")), res))
    res = [dict(r, safe=True) for r, ok in zip(res, oks) if ok]                 # unsafe links never reach the model or the screen
    with _lock: _cache[key] = (time.time(), res)
    return res, None

def format_block(results, error=None) -> str:
    if error: return "[search unavailable]" if "unavailable" in error or "limit" in error else "No results."
    if not results: return "No results."
    return "\n".join(f"[{i + 1}] {r['domain']} | {r['title']}\n{r['snippet']}" for i, r in enumerate(results))

_STOP = set("the a an and or of to in on at for is are was were be it its this that what whats when where who how why which do does did can could will would should my your me i you we they he she right now today latest new news open price yet still near".split())
def relevant(r, query: str) -> bool:
    """does a result mention most of the query's real words? (news search can return unrelated headlines for 'right now' questions)"""
    words = {w for w in re.findall(r"[a-z0-9]+", query.lower()) if len(w) > 2 and w not in _STOP}
    text = (r.get("title", "") + " " + r.get("snippet", "")).lower()
    return not words or sum(w in text for w in words) / len(words) >= 0.6          # most of the key words, not just one ("wadi" alone matched a crash in Wadi Ara)

def nano_block(results, error=None, n=3, chars=260) -> str:
    """the compact search-results turn the Nano models read (used by the server AND the training-data builder, so both look the same).
    results: dicts with url/domain, title, and snippet or content. About 250 tokens for 3 results, so it fits a 512-token window."""
    if error: return "[search unavailable]" if ("unavailable" in error or "limit" in error) else "No results."
    out = []
    for r in (results or [])[:n]:
        d = r.get("domain") or domain_of(r.get("url", "")); t = _clean(r.get("title") or "")[:80]
        sn = _clean(r.get("snippet") or r.get("content") or "")
        if len(sn) > chars: sn = sn[:chars].rsplit(" ", 1)[0].rstrip(",;:") + " ..."
        if d and sn: out.append(f"[{len(out) + 1}] {d} | {t}\n{sn}")
    return "\n".join(out) or "No results."

def verify_sources(answer: str, results):
    """Rewrite the model's trailing 'Sources:' line (any language) so it only lists domains that really were in the results."""
    norm = lambda d: re.sub(r"^www\.", "", d.strip().lower())
    real = {norm(r["domain"]) for r in results}; m = re.search(r"\n*(Sources|المصادر|Fuentes)\s?:\s*(.+)\s*$", answer)
    if not m: return answer, []
    label = m.group(1); cited = [norm(d) for d in re.split(r"[,;،]", m.group(2)) if d.strip()]; ok = [d for d in dict.fromkeys(cited) if d in real]
    body = answer[:m.start()].rstrip()
    return (body + ("\n\n" + label + ": " + ", ".join(ok) if ok else "")), ok
