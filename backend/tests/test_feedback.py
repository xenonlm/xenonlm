"""Run: python3 tests/test_feedback.py (from the backend folder). Feedback save, owner-only take-back, reader list and delete, with Supabase Storage stubbed."""
import os; os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import re, json, time, types, collections, hmac, hashlib, secrets, datetime, concurrent.futures
src = open("app.py").read()
seg = src[src.index("import hmac, secrets, hashlib, datetime, collections"):src.index("# ---------------------------------------------------------------- delete account")]
store = {}; calls = []
class R:
    def __init__(s, code, body=None, text=""): s.status_code = code; s._b = body; s.text = text or json.dumps(body)
    def json(s): return s._b
    def raise_for_status(s): pass
class H:
    def post(s, url, content=None, json=None, headers=None):
        if "/object/list/" in url: return R(200, [{"name": n} for n in store])
        if url.endswith("/bucket"): return R(200, {})
        name = url.rsplit("/", 1)[1]; store[name] = content; return R(200, {})
    def get(s, url, headers=None):
        n = url.rsplit("/", 1)[1]; return R(200, __import__("json").loads(store[n])) if n in store else R(400, {"error": "not_found"})
    def request(s, m, url, headers=None, json=None):
        calls.append((m, url, json, headers.get("Content-Type")))
        if json is None: return R(400, {"message": "Body cannot be empty"})
        for p in json["prefixes"]: store.pop(p, None)
        return R(200, [])
class App:
    def api(s, **k): return lambda f: f
g = {"app": App(), "http": H(), "SUPABASE_URL": "x", "SECRET": "sek", "_admin_headers": lambda: {"Content-Type": "application/json"}, "re": re, "json": json, "time": time,
     "POOL": concurrent.futures.ThreadPoolExecutor(4), "_sweep": lambda *a: None}
def uft(t):
    if t not in ("alice", "bob"): raise PermissionError
    return t
g["user_from_token"] = uft
exec(seg, g)
ok = lambda c, m: print(("PASS " if c else "FAIL ") + m)
r1 = g["feedback"]("alice", json.dumps({"rating": "down", "note": "x", "messages": [{"role": "user", "text": "hi"}]})); n1 = r1.split(" ", 1)[1]
r2 = g["feedback"]("bob", json.dumps({"rating": "up", "messages": []})); n2 = r2.split(" ", 1)[1]
ok(r1.startswith("OK ") and g["FB_NAME"].match(n1), "save returns OK plus the entry name")
ok("own" in json.loads(store[n1]), "stored entry carries the private owner tag")
g["FB_KEY_HASH"] = hashlib.sha256(b"k").hexdigest()
items = json.loads(g["feedback_list"]("k"))["items"]; ok(all("own" not in i for i in items) and len(items) == 2, "owner tag is stripped from the reader's list")
ok(g["feedback_retract"]("bob", json.dumps([n1])) == "OK" and n1 in store, "another user cannot take back someone else's entry")
ok(g["feedback_retract"]("alice", json.dumps([n1])) == "OK" and n1 not in store, "the author can take back their own entry")
ok(g["feedback_retract"]("alice", json.dumps([n1])) == "OK", "taking back an entry that is already gone is fine")
ok(g["feedback_retract"]("alice", json.dumps(["../x.json"])).startswith("ERR"), "bad names are refused")
ok(g["feedback_retract"]("mallory", json.dumps([n2])).startswith("ERR"), "no valid sign-in, no change")
ok(g["feedback_delete"]("k", n2) == "OK" and n2 not in store, "owner delete works")
ok(all(c[2] is not None for c in calls), "every storage DELETE carries a JSON body")
ok(g["feedback_delete"]("wrong", n2).startswith("ERR"), "wrong key refused")
old = f"{int((time.time() - 91 * 86400) * 1000):013d}-aaaaaa.json"; fresh = f"{int((time.time() - 89 * 86400) * 1000):013d}-bbbbbb.json"
store[old] = b"{}"; store[fresh] = b"{}"
ok(g["_fb_prune"]() == 1 and old not in store and fresh in store, "ratings older than 90 days are deleted, newer ones kept")
ok(g["_fb_prune"]() == 0 and fresh in store, "a second prune with nothing old changes nothing")
