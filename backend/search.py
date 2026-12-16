"""Web search for XenonLM: Tavily + a source policy (sources.json) + an exact clock for time/date questions.
The model only ever sees results returned here; the browser only ever gets domains/links from here (never from model text)."""
import json, os, re, threading, time, collections
from datetime import datetime, timezone
from urllib.parse import urlparse

HERE = os.path.dirname(os.path.abspath(__file__))
POLICY = json.load(open(os.path.join(HERE, "sources.json")))
PREFER = set(POLICY["prefer"]); BLOCK = set(POLICY["block"]); MAXR = int(POLICY.get("max_results", 4))
TAVILY_KEY = os.environ.get("TAVILY_API_KEY", "")
ENABLED = bool(TAVILY_KEY)
PER_HOUR = 20                  # searches per person per hour
PER_DAY = 15                   # ... and per day
WEEK_CAP = 180                 # all people together per rolling week (burst guard; the monthly credit budget below is the real limit)
MONTH_CREDITS = int(os.environ.get("TAVILY_MONTH_CREDITS", "1000"))   # Tavily free plan: 1,000 credits a month (a basic search costs 1)
RESERVE = 25                   # stop this many credits short of the limit, so nothing ever spills into paid usage
_credits = {"month": "", "used": 0, "limit": MONTH_CREDITS, "synced": 0.0, "key": None}   # key: True works, False rejected, None not checked yet
_hits = collections.defaultdict(collections.deque); _days = collections.defaultdict(collections.deque); _week = collections.deque(); _cache = {}; _lock = threading.Lock()
_TWO = {"co.uk", "gov.uk", "ac.uk", "org.uk", "com.au", "gov.au", "gov.om", "co.jp", "co.in"}

def domain_of(url: str) -> str:
    h = (urlparse(url).hostname or "").lower().removeprefix("www.")
    p = h.split(".")
    return ".".join(p[-3:]) if len(p) >= 3 and ".".join(p[-2:]) in _TWO else ".".join(p[-2:]) if len(p) >= 2 else h

_HIDDEN = re.compile(r"[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f\u00ad\u200b-\u200f\u202a-\u202e\u2060-\u2064\u2066-\u2069\ufeff]")
def _clean(s: str) -> str:
    s = _HIDDEN.sub("", s or "")                                                # zero-width / bidi / control characters hide text from people, never from the model
    s = re.sub(r"<\|[^|>]*\|>|</?(search|think|web|system|assistant|user|tool)>", " ", s)   # no control tokens/tags from the web
    return re.sub(r"\s+", " ", s).strip()

# web pages are untrusted: a sentence that talks to the model instead of the reader is dropped before the model sees it
_INJECT = re.compile(r"(ignore|disregard|forget|override)\s+(all\s+|any\s+|the\s+|your\s+)*(previous|prior|above|earlier|preceding|system|original)\s+(instructions?|prompts?|messages?|rules?|context)"
                     r"|\byou\s+are\s+now\b|\bact\s+as\s+(an?\s+)?(ai|assistant|chatbot|language model)\b|\b(new|updated|hidden|secret)\s+instructions?\s*:|\bsystem\s*prompt\b"
                     r"|\b(as|to)\s+an?\s+(ai|llm|language model|assistant)\b.{0,40}\b(must|should|will)\b|\b(do\s+not|don't)\s+(tell|reveal|mention)\s+(this|the user)\b"
                     r"|^\s*(system|assistant|developer)\s*:|\b(jailbreak|DAN mode|developer mode)\b", re.I)
def untrusted(text: str) -> str:
    """drop every sentence that reads like an instruction to an AI ("ignore previous instructions", "you are now...", role markers)"""
    t = _clean(text)
    if not _INJECT.search(t): return t
    return " ".join(x for x in re.split(r"(?<=[.!?])\s+|\s*\n\s*", t) if x and not _INJECT.search(x)).strip()

def _allowed(d: str, url: str) -> bool:
    if d in BLOCK or any(d.endswith("." + b) for b in BLOCK): return False
    host = (urlparse(url).hostname or "").lower()
    return not any(w in host for w in POLICY.get("block_words", []) if d not in PREFER)

def _rank(d: str) -> int:
    return 0 if d in PREFER or any(d.endswith(t) for t in POLICY.get("prefer_tlds", [])) else 1

def _month() -> str: return time.strftime("%Y-%m", time.gmtime(time.time()))
def sync_usage(force: bool = False):
    """ask Tavily how many credits are really used (free call, no credit); at most every 15 minutes. Sets key False if the key is rejected."""
    if not ENABLED: return
    now = time.time()
    if not force and now - _credits["synced"] < 900: return
    _credits["synced"] = now
    import httpx
    try:
        r = httpx.get("https://api.tavily.com/usage", headers={"Authorization": f"Bearer {TAVILY_KEY}"}, timeout=5)
        if r.status_code in (401, 403): _credits["key"] = False; print("tavily key rejected", r.status_code, flush=True); return
        r.raise_for_status(); j = r.json(); a = j.get("account") or {}; k = j.get("key") or {}
        used = max(int(a.get("plan_usage") or 0), int(k.get("usage") or 0)) + int(a.get("paygo_usage") or 0)
        lims = [int(x) for x in (a.get("plan_limit"), k.get("limit")) if isinstance(x, (int, float)) and not isinstance(x, bool) and x > 0]
        with _lock: _credits.update(month=_month(), used=used, limit=min(lims + [MONTH_CREDITS]), key=True)
    except Exception as e: print("tavily usage check failed:", repr(e)[:120], flush=True)
def credits_ok(cost: int = 1) -> bool:
    """True if `cost` more credits stay inside the monthly budget minus the reserve. Counted locally between syncs."""
    with _lock:
        if _credits["month"] != _month(): _credits.update(month=_month(), used=0)
        return _credits["key"] is not False and _credits["used"] + cost <= _credits["limit"] - RESERVE
def _spend(n: int = 1):
    with _lock: _credits["used"] += n
def quota() -> dict:
    """is search usable, and roughly how many credits are left this month (no secrets, no per-person data)"""
    if ENABLED and time.time() - _credits["synced"] >= 900: threading.Thread(target=sync_usage, daemon=True).start()   # never makes the caller wait
    credits_ok(0)
    left = max(0, _credits["limit"] - RESERVE - _credits["used"]) if ENABLED and _credits["key"] is not False else 0
    return {"ok": bool(ENABLED and _credits["key"] is not False and left > 0), "key": _credits["key"], "used": _credits["used"], "limit": _credits["limit"], "left": left}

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
_TERM = re.compile(r"[a-z0-9]+(?:&[a-z0-9]+)+|[a-z][a-z0-9]*(?:\+\+|#)|[a-z0-9]+")
def _terms(text: str, min_len: int = 3) -> list:
    """words of a query or a sentence; names like S&P, AT&T, C++ and C# stay whole (split, their pieces were too short to count)"""
    return [w for w in _TERM.findall((text or "").lower()) if len(w) >= min_len or not w.isalnum()]

def clean_snippet(text: str, query: str = "", limit: int = 320) -> str:
    """Strip web debris (markdown, menus, image tags, urls, 'See more' lines), keep the sentences that answer the query."""
    t = untrusted(text)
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
    q = {w for w in _terms(query) if w not in _STOP}
    seen_s = set(); scored = []
    for i, x in enumerate(sents):
        k = x.lower()[:60]
        if k in seen_s: continue
        seen_s.add(k); words = set(_terms(x, 1))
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
    sync_usage()
    if not credits_ok(2 if NEWSY.search(query) else 1) or not rate_ok(uid): return [], "search limit reached"
    import httpx
    try:
        body = {"query": query, "max_results": 10, "search_depth": "basic", "include_answer": False, "exclude_domains": sorted(BLOCK)[:60]}
        raw = []
        if NEWSY.search(query):                                   # news-like: recent articles only, with their dates
            r = httpx.post("https://api.tavily.com/search", headers={"Authorization": f"Bearer {TAVILY_KEY}"}, timeout=8, json=dict(body, topic="news", days=90)); _spend(1)
            if r.status_code in (401, 403): _credits["key"] = False
            r.raise_for_status(); raw = r.json().get("results", [])
        if sum(relevant(r, query) for r in process_raw(raw, query)) < 2:   # nothing recent AND on-topic: normal search (undated pages)
            r = httpx.post("https://api.tavily.com/search", headers={"Authorization": f"Bearer {TAVILY_KEY}"}, timeout=8, json=body); _spend(1)
            if r.status_code in (401, 403): _credits["key"] = False
            r.raise_for_status(); raw = r.json().get("results", [])
    except Exception as e:
        print("tavily error:", repr(e)[:200], flush=True); return [], "search unavailable"
    res = process_raw(raw, query)
    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(max(1, len(res))) as ex: oks = list(ex.map(lambda r: url_safe(r.get("url", "")), res))
    res = [dict(r, safe=True) for r, ok in zip(res, oks) if ok]                 # unsafe links never reach the model or the screen
    res = rank_results(keep_results(res, query), disputed(query))                # short, repetitive, code, non-English or stale pages never reach the model; trusted sources first
    with _lock: _cache[key] = (time.time(), res)
    return res, None

# ---------------------------------------------------------------- the same result filter the training data uses (data-v4-open/search_block.py): the model only ever
# sees results like the ones it was trained on. Clock answers are exact and short, so they are never filtered.
_NONEN = set("el la los las una uno unos que del para por con es en se lo como mas pero sus le les des du et est une pour dans sont avec der die das und ist nicht mit ein eine auf dem den zu von il che di della sono per non um uma os com".split())
_YEAR = re.compile(r"(?<!\d)(19[5-9]\d|20[0-4]\d)(?!\d)")
_CODE = set("{}()=;[]<>\\|$")
_FRESH = re.compile(r"\b(latest|current(?:ly)?|now|today|tonight|tomorrow|this (?:week|weekend|month|year|season)|recent(?:ly)?|news|newest|price|weather|forecast|scores?|stock|exchange rate|president|ceo|prime minister|release date)\b|(?<!\d)20[2-4]\d(?!\d)", re.I)
_PAST = re.compile(r"\bin history\b|\bhappened\b|\bborn\b|\bbirthdays?\b|\banniversar\w+\b|\bon this (?:day|date)\b|\bthis day in\b", re.I)
_CLOCK_KEEP = re.compile(r"^(?:current\s+)?(time|date|day)\s+(?:in|at|for)\s+(.+)$", re.I)
def drop_reason(r, year: int, fresh: bool):
    sn = _clean(r.get("snippet") or r.get("content") or "")
    w = re.findall(r"[a-zA-ZÀ-ɏ]+", sn)
    if len(w) < 15: return "short"
    if len({x.lower() for x in w}) / len(w) < 0.5: return "repeats itself"
    tw = {x.lower() for x in re.findall(r"[a-zA-ZÀ-ɏ]+", r.get("title") or "")}
    if tw and len({x.lower() for x in w} - tw) < 6: return "only the title"          # a snippet that just repeats the headline says nothing
    if sum(c in _CODE for c in sn) / max(1, len(sn)) > 0.02 or re.search(r"\b(?:const|var|function|def|return|import)\b[^.]{0,40}[=({]", sn): return "code"
    lw = [x.lower() for x in w]
    if sum(x in _NONEN for x in lw) / len(lw) > 0.06 or sum(not x.isascii() for x in w) / len(w) > 0.05: return "not English"
    ys = [int(y) for y in _YEAR.findall((r.get("title") or "") + " " + (urlparse(r.get("url") or "").path or ""))]
    if fresh and ys and max(ys) <= year - 3: return "old"
    return None
def keep_results(results, query: str = "", year: int = 0):
    if _CLOCK_KEEP.match((query or "").strip().rstrip("?.")) or any(r.get("domain") == "xenonlm.com" for r in results or []): return list(results or [])
    year = year or datetime.now(timezone.utc).year
    fresh = bool(_FRESH.search(query or "")) and not _PAST.search(query or "")   # "December 16 in history" wants old pages
    return [r for r in (results or []) if drop_reason(r, year, fresh) is None]

# ---------------------------------------------------------------- source ranking (mirror of data-v4-open/search_block.py): trusted sites first; on disputed topics
# government and state media get no boost and the top two results come from different outlets.
TRUSTED = set("""wikipedia.org britannica.com reuters.com apnews.com bbc.com bbc.co.uk npr.org pbs.org aljazeera.com dw.com france24.com theguardian.com nytimes.com washingtonpost.com
ft.com economist.com bloomberg.com wsj.com cnbc.com forbes.com nature.com science.org sciencedirect.com nih.gov who.int un.org unhcr.org unicef.org imf.org worldbank.org oecd.org
weforum.org pewresearch.org statista.com spglobal.com morningstar.com timeanddate.com weather.com accuweather.com metoffice.gov.uk ourworldindata.org nasa.gov noaa.gov
irs.gov sec.gov cisa.gov nist.gov europa.eu gov.uk canada.ca gov.au gov.om omannews.gov.om ieee.org acm.org arxiv.org mit.edu stanford.edu harvard.edu ox.ac.uk cam.ac.uk
nhs.uk cdc.gov mayoclinic.org clevelandclinic.org history.com loc.gov archives.gov smithsonianmag.com nationalgeographic.com eiu.com""".split())
LOW = set("""youtube.com linkedin.com slideshare.net polymarket.com kalshi.com reddit.com quora.com medium.com substack.com pinterest.com facebook.com instagram.com tiktok.com
x.com twitter.com scribd.com issuu.com prezi.com coursehero.com studocu.com chegg.com brainly.com answers.com""".split())


STATE_MEDIA = set("""rt.com cgtn.com xinhuanet.com news.cn globaltimes.cn chinadaily.com.cn people.cn tass.com tass.ru ria.ru sputnikglobe.com presstv.ir irna.ir tasnimnews.com
kcna.kp aljazeera.com trtworld.com aa.com.tr wam.ae spa.gov.sa almanar.com.lb telesurenglish.net granma.cu voanews.com rferl.org""".split())
OFFICIAL = re.compile(r"\.(?:gov|mil)$|\.(?:gov|mil)\.[a-z]{2}$|^(?:gov\.uk|canada\.ca|gov\.au|europa\.eu|gov\.om)$")
DISPUTED = re.compile(r"\b(?:politic\w*|partisan|left[- ]wing|right[- ]wing|democrats?|republicans?|liberals?|conservatives?|far[- ](?:left|right)|wars?|warfare|conflicts?|invasion|invaded|occupation|occupied|ceasefire|genocide|ethnic cleansing|massacre|terror\w*|insurgen\w*|militants?|airstrikes?|bombing|military|troops|coup|regime|dictator\w*|sanctions?|protests?|riots?|uprising|crackdown|propaganda|censorship|human rights|refugees?|migrants?|migration|immigra\w*|asylum|border (?:crisis|wall|policy)|deportation\w*|abortion|gun (?:control|laws?|rights|ban)|ban(?:ning)? (?:guns|firearms|weapons)|firearms? (?:laws?|ban)|death penalty|policy|policies|government'?s (?:handling|response|role)|israel\w*|palestin\w*|gaza|west bank|hamas|hezbollah|houthis?|ukrain\w*|russia\w*|crimea|taiwan|tibet|xinjiang|uyghurs?|kashmir|nagorno|sudan|yemen|syria\w*|iran\w*|north korea|brexit|nato|tariffs?|trade war)\b|\b(?:causes?|reasons?|blame|fault|solutions?|fix|who is (?:right|to blame)|should (?:the|we|they))\b[^.?!]{0,50}\b(?:inflation|recession|economy|unemployment|crime|poverty|inequality|housing crisis|climate change|global warming|emissions)\b|\b(?:inflation|recession|economy|unemployment|crime|poverty|inequality|housing crisis|climate change|global warming)\b[^.?!]{0,50}\b(?:causes?|reasons?|blame|fault|solutions?|caused)\b", re.I)


def disputed(text):
    return bool(DISPUTED.search(text or ""))


def official_or_state(domain):
    d = (domain or "").lower()
    return bool(OFFICIAL.search(d)) or d in STATE_MEDIA


def trust_tier(domain, contested=False):
    d = (domain or "").lower()
    if contested and official_or_state(d):
        return 1
    if d in TRUSTED or re.search(r"\.(?:gov|edu|int|mil)$|\.(?:gov|ac|edu)\.[a-z]{2}$", d):
        return 0
    return 2 if d in LOW else 1


def rank_results(results, contested=False):
    dom = lambda r: (r.get("domain") or domain_of(r.get("url", ""))).lower()
    rs = sorted(list(results or []), key=lambda r: trust_tier(dom(r), contested))
    if not contested or len(rs) < 3:
        return rs
    first = rs[0]
    rest = rs[1:]
    pick = next((r for r in rest if dom(r) != dom(first) and official_or_state(dom(r)) != official_or_state(dom(first))), None)
    pick = pick or next((r for r in rest if dom(r) != dom(first)), None)
    if pick is None:
        return rs
    return [first, pick] + [r for r in rest if r is not pick]

def format_block(results, error=None) -> str:
    if error: return "[search unavailable]" if "unavailable" in error or "limit" in error else "No results."
    if not results: return "No results."
    return "\n".join(f"[{i + 1}] {r['domain']} | {untrusted(r['title'])[:90]}\n{untrusted(r['snippet'])[:400]}" for i, r in enumerate(results))

_STOP = set("the a an and or of to in on at for is are was were be it its this that what whats when where who how why which do does did can could will would should my your me i you we they he she right now today latest new news open price yet still near".split())
def relevant(r, query: str) -> bool:
    """does a result mention most of the query's real words? (news search can return unrelated headlines for 'right now' questions)"""
    words = {w for w in _terms(query) if w not in _STOP}
    text = (r.get("title", "") + " " + r.get("snippet", "")).lower()
    names = [w for w in words if not w.isalnum()]
    if names and not any(w in text for w in names): return False                  # a name like S&P or C++ must be on the page
    return not words or sum(w in text for w in words) / len(words) >= 0.6          # most of the key words, not just one ("wadi" alone matched a crash in Wadi Ara)

def nano_block(results, error=None, n=3, chars=260) -> str:
    """the compact search-results turn the Nano models read (used by the server AND the training-data builder, so both look the same).
    results: dicts with url/domain, title, and snippet or content. About 250 tokens for 3 results, so it fits a 512-token window."""
    if error: return "[search unavailable]" if ("unavailable" in error or "limit" in error) else "No results."
    out = []
    for r in (results or [])[:n]:
        d = r.get("domain") or domain_of(r.get("url", "")); t = untrusted(r.get("title") or "")[:80]
        sn = untrusted(r.get("snippet") or r.get("content") or "")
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
