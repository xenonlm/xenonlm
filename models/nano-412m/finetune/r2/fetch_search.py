"""Run real Tavily searches the SAME way the server does (search.py: news first for newsy queries, then normal), cache the raw JSON privately.
Usage: python3 fetch_search.py search_qs1  (skips queries already cached; prints credits used)"""
import sys, os, json, hashlib, importlib, httpx
sys.path.insert(0, os.path.expanduser("~/xenon/backend")); import search as S
KEY = open(os.path.expanduser("~/.secrets/tavily")).read().strip()
OUT = os.path.expanduser("~/xenon/models/nano-412M-v2/private/search_raw")
Q = importlib.import_module(sys.argv[1]).Q; used = 0
def call(body):
    global used; used += 1
    r = httpx.post("https://api.tavily.com/search", headers={"Authorization": f"Bearer {KEY}"}, timeout=20, json=body); r.raise_for_status(); return r.json().get("results", [])
for user, q in Q:
    f = os.path.join(OUT, hashlib.sha1(q.lower().encode()).hexdigest()[:16] + ".json")
    if os.path.exists(f): continue
    body = {"query": q, "max_results": 10, "search_depth": "basic", "include_answer": False, "exclude_domains": sorted(S.BLOCK)[:60]}
    raw = []; mode = "normal"
    try:
        if S.NEWSY.search(q): raw = call(dict(body, topic="news", days=90)); mode = "news"
        if len(S.process_raw(raw, q)) < 2: raw = call(body); mode = "normal" if mode == "normal" else "news->normal"
    except Exception as e: print("ERR", q, repr(e)[:120]); continue
    json.dump({"user": user, "query": q, "mode": mode, "raw": raw}, open(f, "w"), ensure_ascii=False)
print("credits used:", used, "| cached files:", len(os.listdir(OUT)))
