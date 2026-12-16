"""Run: python3 tests/test_engine_ct2.py (from the backend folder). Tests engine_ct2.py's logic with stand-ins for ctranslate2 and tokenizers:
streaming text, stop on the stop button, the repeat/ctx budget, and the load-time self-test."""
import json, os, sys, tempfile, threading, types
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
VOCAB = {"<|endoftext|>": 0, "<|im_start|>": 1, "<|im_end|>": 2, "<|pad|>": 3, "a": 4, "b": 5, "c": 6, " d": 7, "<search>": 8, "</search>": 9, "q": 10, "\n": 11, "x": 12}
class Enc:
    def __init__(s, ids): s.ids = ids
class FakeTok:
    def encode(s, text):
        ids = []; i = 0
        while i < len(text):
            for tok in sorted(VOCAB, key=len, reverse=True):
                if text.startswith(tok, i): ids.append(VOCAB[tok]); i += len(tok); break
            else: i += 1
        return Enc(ids)
    def decode(s, ids): return "".join({v: k for k, v in VOCAB.items()}[i] for i in ids if i > 3)
    def id_to_token(s, i): return {v: k for k, v in VOCAB.items()}[i]
    @staticmethod
    def from_file(p): return FakeTok()
sys.modules["tokenizers"] = types.SimpleNamespace(Tokenizer=FakeTok)
class Step:
    def __init__(s, tid): s.token_id = tid
class FakeGen:
    script = [4, 5, 6, 7, 4]; fail = False; last = {}; queue = []; prompts = []
    def __init__(s, *a, **k): s.k = k
    ALLOWED = {"max_length", "sampling_topk", "sampling_temperature", "repetition_penalty", "end_token"}
    def generate_tokens(s, prompt, **k):
        bad = set(k) - FakeGen.ALLOWED
        if bad: raise TypeError(f"generator_generate_tokens() got an unexpected keyword argument {sorted(bad)[0]!r}")
        if FakeGen.fail: raise RuntimeError("unsupported compute type")
        FakeGen.last = dict(prompt=prompt, **k); FakeGen.prompts.append("".join(prompt))
        sc = FakeGen.queue.pop(0) if FakeGen.queue else FakeGen.script
        def it():
            for tid in sc[:k["max_length"]]: yield Step(tid)
        return it()
sys.modules["ctranslate2"] = types.SimpleNamespace(Generator=FakeGen)
import engine_ct2
d = tempfile.mkdtemp(); open(os.path.join(d, "tokenizer.json"), "w").write("{}"); json.dump({"ctx": 40}, open(os.path.join(d, "config.json"), "w"))
ok = True
def check(name, cond):
    global ok; ok = ok and cond; print(("PASS " if cond else "FAIL ") + name)
E = engine_ct2.Engine(d, d, threads=4)
hist = [{"role": "user", "content": "ab"}]
out = list(E.respond(hist, {}, False, "mid", None, threading.Event(), max_reply=10))
text = "".join(v for k, v in out if k == "delta")
check("streams the reply text", text == "abc d" + "a")
check("ends with an end event", out[-1][0] == "end")
check("prompt is sent as token strings in the chat format", FakeGen.last["prompt"][0] == "<|im_start|>" and "<|im_end|>" in FakeGen.last["prompt"] and FakeGen.last["prompt"].count("<|im_start|>") == 2)
check("stop tokens are passed", "<|im_end|>" in FakeGen.last["end_token"])
FakeGen.script = [4, 5, 2, 6]
check("an end token ends the reply and is never shown", "".join(v for k, v in E.respond(hist, {}, False, "mid", None, threading.Event(), max_reply=10) if k == "delta") == "ab")
FakeGen.script = [4, 5, 6, 7, 4]
check("reply length is capped by max_reply", FakeGen.last["max_length"] == 10)
ev = threading.Event(); ev.set()
check("the stop button ends the reply early", [v for k, v in E.respond(hist, {}, False, "mid", None, ev, max_reply=10) if k == "delta"] == [])
long_hist = [{"role": "user", "content": "a" * 60}]
check("a full context gives an empty reply, not a crash", [k for k, v in E.respond(long_hist, {}, False, "mid", None, threading.Event(), max_reply=10)] == ["end"])
# ---- search format (only for models whose config says "search": true)
d2 = tempfile.mkdtemp(); open(os.path.join(d2, "tokenizer.json"), "w").write("{}"); json.dump({"ctx": 400, "search": True}, open(os.path.join(d2, "config.json"), "w"))
S = engine_ct2.Engine(d2, d2, threads=4); calls = []; texts = []
_r = S.render; S.render = lambda *a, **k: (texts.append(_r(*a, **k)), texts[-1])[1]
def sfn(q): calls.append(q); return [{"title": "T", "url": "https://www.example.com/x", "content": "Opens at 8 am daily."}], None
FakeGen.queue = [[4, 11, 8, 10, 9, 5, 5], [12, 2]]; FakeGen.prompts = []; texts.clear()
ev2 = list(S.respond([{"role": "user", "content": "ab"}], {}, True, "mid", sfn, threading.Event(), max_reply=50))
shown = "".join(v for k, v in ev2 if k == "delta")
check("search on: the model's query is run once", calls == ["q"])
check("search on: the <search> call is never shown, the answer is", "<search>" not in shown and "q" not in shown and shown.endswith("x"))
check("search on: status shown while searching", ("status", "Searching the web…") in ev2)
check("search on: results reach the model as a search turn", "<|im_start|>search\n[1] example.com | T\nOpens at 8 am daily.<|im_end|>" in texts[-1] and "<search>q</search><|im_end|>" in texts[-1])
check("search on: the prompt says search is on", texts[0].startswith("<|im_start|>system\nsearch: on<|im_end|>"))
check("search on: end info names the query", ev2[-1] == ("end", {"searched": {"query": "q"}}))
calls.clear(); FakeGen.queue = [[4, 8, 10, 9, 2]]; FakeGen.prompts = []; texts.clear()
ev3 = list(S.respond([{"role": "user", "content": "ab"}], {}, False, "mid", sfn, threading.Event(), max_reply=50))
check("search off: nothing is searched, and the prompt says search is off", calls == [] and texts[0].startswith("<|im_start|>system\nsearch: off"))
FakeGen.queue = []; FakeGen.prompts = []
list(E.respond(hist, {}, True, "mid", sfn, threading.Event(), max_reply=10))
check("old models (no search flag) get no system line", not FakeGen.prompts[0].startswith("<|im_start|>system"))
# long chat + search: trimming must never drop the latest question
calls.clear(); FakeGen.queue = [[8, 10, 9], [12, 2]]; texts.clear()
long = [{"role": "user", "content": "a" * 150}, {"role": "assistant", "content": "b" * 150}, {"role": "user", "content": "c" * 30}]
list(S.respond(long, {}, True, "mid", sfn, threading.Event(), max_reply=50))
check("long chat: the latest question survives trimming in the search step", ("c" * 30) in texts[-1] and ("a" * 150) not in texts[-1])
FakeGen.queue = [[8, 10, 9, 2]]; calls.clear()
ev4 = "".join(v for k, v in S.respond([{"role": "user", "content": "ab"}], {}, False, "mid", sfn, threading.Event(), max_reply=50) if k == "delta")
check("search off but he tries to search: no raw tag, says search is off", "<search>" not in ev4 and "Web search is off" in ev4 and calls == [])
import search as websearch
check("nano_block trims long snippets and numbers results", websearch.nano_block([{"url": "https://a.com", "title": "A", "content": "w " * 400}]).startswith("[1] a.com | A") and len(websearch.nano_block([{"url": "https://a.com", "title": "A", "content": "w " * 400}])) < 300)
check("nano_block reports errors plainly", websearch.nano_block([], "search unavailable") == "[search unavailable]" and websearch.nano_block([]) == "No results.")
out = list(E.respond([{"role": "user", "content": "what time is it?"}], {"tz": "Asia/Dubai"}, False, "mid", None, threading.Event()))
check("time questions are answered from the clock, not the model", out[0][0] == "delta" and out[0][1].startswith("It's ") and " on " in out[0][1] and out[-1] == ("end", {"searched": None}))
check("a bad time zone falls back to UTC instead of failing", engine_ct2.clock_answer("what's the date today", {"tz": "../etc"}) is not None)
check("'what is time' and 'time complexity' go to the model", engine_ct2.clock_answer("what is time", {}) is None and engine_ct2.clock_answer("what is the time complexity of quicksort", {}) is None)
FakeGen.fail = True
try: engine_ct2.Engine(d, d); check("a broken CT2 setup fails at load (so the app falls back)", False)
except RuntimeError: check("a broken CT2 setup fails at load (so the app falls back)", True)
sys.exit(0 if ok else 1)
