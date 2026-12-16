"""Run: python3 tests/test_search_rules.py (from the backend folder). Checks the server's result filter (the same rules as the training data)
and that names like S&P, AT&T, C++ and C# count when judging whether a result is on topic."""
import os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import search as S
ok = True
def check(name, cond):
    global ok; ok = ok and bool(cond); print(("PASS " if cond else "FAIL ") + name)

check("S&P stays one word", "s&p" in S._terms("current top 10 S&P companies"))
check("AT&T, C++ and C# stay whole", {"at&t", "c++", "c#"} <= set(S._terms("AT&T vs C++ and C# news")))
sp = {"title": "S&P 500 companies by weight", "snippet": "The largest S&P 500 companies by market value are Nvidia, Microsoft and Apple, which together make up a big share of the index."}
fda = {"title": "Top 10 Companies With FDA Drug Shortage Listings", "snippet": "The top 10 companies with the most current FDA drug shortage listings include several generic makers that supply hospitals."}
check("an S&P page is on topic for an S&P question", S.relevant(sp, "top 10 S&P companies"))
check("an FDA list is not on topic for an S&P question", not S.relevant(fda, "top 10 S&P companies"))
clock = S.clock_result("time in Tokyo")
check("the exact clock answer exists", clock and clock[0]["domain"] == "xenonlm.com")
check("clock answers are never filtered (they are short on purpose)", S.keep_results(clock, "time in Tokyo") == clock)
check("clock answers pass even under another query wording", S.keep_results(clock, "what's the time over there") == clock)
long_en = "Copenhagen was named the most liveable city in the world for the second year in a row, followed by Vienna and Melbourne, in the latest yearly index of living conditions."
good = {"domain": "archdaily.com", "title": "Most liveable cities 2026", "url": "https://archdaily.com/x", "snippet": long_en}
check("a normal English result is kept", S.keep_results([good], "most liveable cities 2026", 2026) == [good])
check("a short result is dropped", S.drop_reason({"snippet": "Too short to say anything."}, 2026, True) == "short")
check("code is dropped", S.drop_reason({"snippet": "const list = document.getElementById('todo'); function add(item) { list.appendChild(item); } return list; this adds items to the page quickly"}, 2026, False) == "code")
check("Spanish is dropped", S.drop_reason({"snippet": "El precio de la vivienda en la ciudad es muy alto para los jóvenes que buscan una casa con sus familias y no pueden pagar"}, 2026, False) == "not English")
old = {"domain": "cnbc.com", "title": "Top stocks to buy in 2018", "url": "https://cnbc.com/2018/01/02/x", "snippet": long_en}
check("a page 3+ years old is dropped for a question about now", S.keep_results([old], "latest top stocks", 2026) == [])
check("the same page is kept for a history question", S.keep_results([old], "when was lego founded", 2026) == [old])
hist = {"domain": "onthisday.com", "title": "What happened on December 16 in 1773", "url": "https://onthisday.com/1773/12/16", "snippet": long_en}
check("a today-in-history search keeps pages with old years", S.keep_results([hist], "December 16 in history today", 2026) == [hist])
check("births and anniversaries keep old years too", S.keep_results([hist], "famous people born today", 2026) == [hist])
h19 = dict(hist, title="What happened on December 16, 2019", url="https://onthisday.com/2019/12/16")
check("a today-in-history search keeps a 2019 page", S.keep_results([h19], "December 16 in history today", 2026) == [h19])
check("a news search still drops a 2019 page", S.keep_results([h19], "latest news today", 2026) == [])
tonly = {"title": "Oman central bank holds rates steady in December", "url": "https://x.com/a", "snippet": "Oman central bank holds rates steady in December rates December bank central Oman holds steady again today in the news"}
check("a snippet that only repeats its title is dropped", S.drop_reason(tonly, 2026, False) == "only the title")
mk = lambda d: {"domain": d, "title": "t", "snippet": "s", "url": "https://" + d + "/x"}
check("trusted sites rank before unknown ones", S.rank_results([mk("randomblog.com"), mk("reuters.com")], False)[0]["domain"] == "reuters.com")
check("official sites rank first for plain facts", S.rank_results([mk("randomblog.com"), mk("irs.gov")], False)[0]["domain"] == "irs.gov")
check("wars and blame questions are disputed", S.disputed("who is to blame for the war in ukraine"))
check("a tax deadline question is not disputed", not S.disputed("when is the tax filing deadline"))
out = S.rank_results([mk("rt.com"), mk("cgtn.com"), mk("reuters.com"), mk("bbc.com")], True)
check("disputed: state media get no boost", out[0]["domain"] in ("reuters.com", "bbc.com"))
check("disputed: top two come from different outlets", len({r["domain"] for r in out[:2]}) == 2)
check("disputed: the top two are not both official or state", not (S.official_or_state(out[0]["domain"]) and S.official_or_state(out[1]["domain"])))
check("ranking never drops a result", len(out) == 4 and len(S.rank_results([], True)) == 0)
sys.exit(0 if ok else 1)

