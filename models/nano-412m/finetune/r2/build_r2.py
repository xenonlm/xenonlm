"""assemble round-2 rows -> out/r2_rows.jsonl (+ code needed by the trainer) for the private Kaggle dataset xenon-nano-r2"""
import json, random, collections, shutil, os, sys
sys.path.insert(0, ".")
import seeds_feelings, feel2, feel3, eggs, coding, build_search
rng = random.Random(11); R = []
import gaps
hand = seeds_feelings.S + feel2.F + feel3.K + gaps.G
R += [json.loads(json.dumps(r)) for r in hand for _ in range(2)]          # x2 (x2 epochs = 4 sightings): enough to learn, not enough to copy          # x3: fresh typos each copy and each epoch
R += eggs.build(2)
import minitok
_code = coding.build_rows(rng, 420, 150) + coding.edit_rows(rng, 480) + coding.continue_rows(rng, 140)
_cap = {"code_game": 340, "code_edit": 260, "code_continue": 100}; _n = collections.Counter()
for r in _code:                                                     # keep only rows that fit the 512 window (system line + whole conversation)
    if minitok.row_tokens(r) + 8 <= 500 and _n[r["cat"]] < _cap[r["cat"]]: _n[r["cat"]] += 1; R.append(r)
print("code rows kept:", dict(_n))
R += build_search.build("search_qs1", "search_ans1")
R += build_search.build("search_qs2", "search_ans2", seed=1)
R += json.load(open("search_near.json"))
os.makedirs("out", exist_ok=True)
with open("out/r2_rows.jsonl", "w") as f:
    for r in R: f.write(json.dumps(r, ensure_ascii=False) + "\n")
for p in ["r2train.py", "noise2.py", "coding.py", "games.py", "games_compact.py"]: shutil.copy(p, "out/" + p)
c = collections.Counter(r["cat"] for r in R); print(len(R), "rows"); print(dict(c.most_common()))
