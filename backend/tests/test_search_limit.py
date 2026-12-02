"""Run: python3 tests/test_search_limit.py (from the backend folder). Checks the web-search limits per hour, per day and for everyone together."""
import os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import search
now = [1_000_000.0]
search.time.time = lambda: now[0]
ok = True
def check(name, cond):
    global ok; ok = ok and cond; print(("PASS " if cond else "FAIL ") + name)

n = sum(search.rate_ok("u1") for _ in range(40))
check(f"one person gets {search.PER_DAY} searches a day (got {n})", n == search.PER_DAY)
now[0] += 25 * 3600
check("a day later that person can search again", search.rate_ok("u1"))
search._week.clear(); search._days.clear(); search._hits.clear()
allowed = sum(search.rate_ok(f"user{i}") for i in range(300))
check(f"everyone together is capped at {search.WEEK_CAP} a week (got {allowed})", allowed == search.WEEK_CAP)
now[0] += 8 * 24 * 3600
check("a week later the shared budget is back", search.rate_ok("new"))
for i in range(3000): search._hits[f"old{i}"].append(now[0] - 10_000)       # people who stopped coming
now[0] += 100; search.rate_ok("trigger")
check("people not seen for a while are forgotten", len(search._hits) < 100)
# news results that don't mention most of the question's words are off-topic (the server then falls back to a normal search)
import search as _S
assert _S.relevant({"title": "Wadi Shab closed after floods", "snippet": "..."}, "is wadi shab open right now")
assert not _S.relevant({"title": "Helicopter crash in Wadi Ara", "snippet": "Two injured"}, "is wadi shab open right now")
assert not _S.relevant({"title": "Storm in Cumbria", "snippet": "amber wind warning"}, "is there a storm coming to oman")
assert _S.relevant({"title": "Cyclone warning for Oman", "snippet": "a storm is coming to the coast"}, "is there a storm coming to oman")
assert not _S.relevant({"title": "Microsoft agent framework hijacked", "snippet": "malware in a Python package"}, "latest python version")
assert _S.relevant({"title": "Python 3.15 released", "snippet": "the new version adds"}, "latest python version")
print("relevance check ok")
sys.exit(0 if ok else 1)

