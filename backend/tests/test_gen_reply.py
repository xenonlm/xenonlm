"""Run: python3 tests/test_gen_reply.py (from the backend folder). Takes the engine glue out of app.py and runs it with a stand-in engine:
the prompt length uses only user/assistant turns, a reply streams its words, the stop slot is registered, and the 412M uses its own reply cap."""
import json, os, sys, threading, time
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app.py"), encoding="utf-8").read()
code = src[src.index("def _eng("):src.index("UUID_RE =")]
class Tok:
    def __call__(self, text, add_special_tokens=False): return {"input_ids": list(range(len(text.split())))}
class Eng:
    def __init__(self): self.lock = threading.Lock(); self.tok = Tok(); self.seen = None
    def render(self, msgs): return " ".join(m["content"] for m in msgs)
    def count(self, text): return len(text.split())
    def respond(self, hist, ctx, web_on, level, search_fn, stop_ev, max_reply, temperature):
        self.seen = max_reply; yield ("delta", "hello "); yield ("delta", "world"); yield ("end", {"searched": None})
big, small = Eng(), Eng()
class WS: web_search = staticmethod(lambda uid, q: ([], None))
env = dict(json=json, threading=threading, time=time, ENGINE=big, ENGINES={"xenon-nano-v3": small}, MAX_REPLY=160, SECOND_MAX_REPLY=448, STOP={}, websearch=WS)
exec(code, env)
ok = True
def check(name, cond):
    global ok; ok = ok and cond; print(("PASS " if cond else "FAIL ") + name)
check("an unknown model id uses the main engine", env["_eng"]("nope") is big and env["_eng"]("") is big)
check("a known model id uses its own engine", env["_eng"]("xenon-nano-v3") is small)
check("prompt length counts the turns", len(env["_prompt_len"]([{"role": "user", "content": "a b c"}, {"role": "assistant", "content": "d e", "search": {"query": "x"}}], big)) == 5)
X = {}; ev = list(env["_gen_reply"](X, "u1", "c1", [{"role": "user", "content": "hi"}], False, 1000, big))
check("the reply streams its deltas", [json.loads(e)["v"] for e in ev] == ["hello ", "world"] and X["text"] == "hello world")
check("stats carry the token count and no search", X["stats"]["tokens"] == 2 and X["search_info"] is None)
check("the stop slot is registered for this chat", ("u1", "c1") in env["STOP"])
check("the main engine reply cap is 160", big.seen == 160)
list(env["_gen_reply"]({}, "u1", "c2", [{"role": "user", "content": "hi"}], False, 1000, small))
check("the 412M reply cap is 448", small.seen == 448)
list(env["_gen_reply"]({}, "u1", "c3", [{"role": "user", "content": "hi"}], False, 5, big))
check("a tiny request is raised to at least 16 tokens", big.seen == 16)
sys.exit(0 if ok else 1)
