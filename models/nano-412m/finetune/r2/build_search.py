"""search rows for round 2, from REAL cached Tavily results (private) + hand-written answers.
row formats (system line = what the server sends for search-trained models):
  ON + search : system "search: on" | user | assistant "<think>goal</think>\\n<search>q</search>" | search <nano_block> | assistant answer
  ON, no need : system "search: on" | user | assistant "<think>goal</think>\\nanswer"
  OFF         : system "search: off" | user | assistant answer (says search is off + how to turn it on, plus what he knows)"""
import sys, os, json, hashlib, random
sys.path.insert(0, os.path.expanduser("~/xenon/backend")); import search as S
D = os.path.expanduser("~/xenon/models/nano-412M-v2/private/search_raw")
def sysm(on): return {"role": "system", "content": f"search: {'on' if on else 'off'}"}
def U(t): return {"role": "user", "content": t}
def X(t): return {"role": "assistant", "content": t}
OFF = ["Web search is off right now, so I can't look that up. You can turn it on in the + menu (Web search) and ask again.",
       "I'd need to search for that, and web search is off. Turn it on from the + menu and I'll check.",
       "That's something I'd have to look up, but search is switched off. Switch on Web search in the + menu and ask me again.",
       "I can't check that without web search, and it's off at the moment. It's in the + menu if you want to turn it on.",
       "Search is off, so I can't get current info on that. Turn on Web search (+ menu) and I'll find it.",
       "I don't have live info without web search, and it's turned off. Flip on Web search in the + menu and ask again.",
       "That changes over time, so I'd have to search, but web search is off. You can switch it on from the + menu.",
       "No web search right now, so I can't check. Turn it on in the + menu (Web search) and I'll look it up.",
       "I'd be guessing without a search, and search is off. Turn on Web search from the + menu and I'll check properly.",
       "Can't look that up with search switched off. It's under the + menu if you want to turn it on."]
def build(qmod, amod, seed=0):
    rng = random.Random(seed); Q = __import__(qmod).Q; M = __import__(amod); rows = []
    for i, (user, q) in enumerate(Q):
        goal, ans = M.A[i]
        if ans is None:                                           # search can't help: answer directly, with search on or off
            for on in (True, False): rows.append({"cat": "search_none", "messages": [sysm(on), U(user), X(f"<think>\n{goal}\n</think>\n{M.NOSEARCH[i]}")]})
            continue
        r = json.load(open(os.path.join(D, hashlib.sha1(q.lower().encode()).hexdigest()[:16] + ".json")))
        block = S.nano_block(S.process_raw(r["raw"], q))
        rows.append({"cat": "search", "messages": [sysm(True), U(user), X(f"<think>\n{goal}\n</think>\n<search>{q}</search>"), {"role": "search", "content": block}, X(ans)]})
        if rng.random() < 0.25:                                   # same question with search off
            rows.append({"cat": "search_off", "messages": [sysm(False), U(user), X(rng.choice(OFF))]})
    return rows
if __name__ == "__main__":
    rows = build("search_qs1", "search_ans1")
    with open("search_rows1.jsonl", "w") as f:
        for r in rows: f.write(json.dumps(r, ensure_ascii=False) + "\n")
    import collections; print(len(rows), collections.Counter(r["cat"] for r in rows))
