"""Run: python3 tests/test_chat_limit.py (from the backend folder). Takes the per-user chat limit code out of app.py and runs it with stand-ins:
one person may have 2 replies running; a third is refused; the slot is freed when a reply ends or the page disconnects; other people are not affected."""
import collections, json, os, sys, threading
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app.py"), encoding="utf-8").read()
code = src[src.index("MAX_ACTIVE_CHATS = 2"):src.index("def _chat_inner(")]
class FakeApp:
    def api(self, **kw): return lambda f: f
state = {}
def user_from_token(tok):
    if tok == "bad": raise PermissionError("not signed in")
    return tok
def _chat_inner(*a):
    yield "start"; yield "end"
env = dict(collections=collections, threading=threading, json=json, app=FakeApp(), user_from_token=user_from_token, _chat_inner=_chat_inner, Iterator=__import__("typing").Iterator, MAX_REPLY=512)
exec(code, env); chat = env["chat"]; ACTIVE = env["_ACTIVE"]
args = ("c", False, 0.7, 0.9, 512, False, "", "base", "", "", "")
ok = True
def check(name, cond):
    global ok; ok = ok and cond; print(("PASS " if cond else "FAIL ") + name)
g1 = chat("alice", *args); next(g1); g2 = chat("alice", *args); next(g2)
check("two replies for one person are running", ACTIVE["alice"] == 2)
g3 = chat("alice", *args); first = json.loads(next(g3))
check("a third reply is refused with an error", first.get("t") == "error")
check("a refused reply does not take a slot", ACTIVE["alice"] == 2)
gb = chat("bob", *args)
check("another person is not affected", next(gb) == "start")
list(g1)
check("a slot is freed when a reply ends", ACTIVE["alice"] == 1)
g2.close()
check("a slot is freed when the page disconnects", "alice" not in ACTIVE)
gb.close()
check("everything is released at the end", len(ACTIVE) == 0)
check("a bad token goes through to the real function (it answers the error)", list(chat("bad", *args)) == ["start", "end"])
sys.exit(0 if ok else 1)
