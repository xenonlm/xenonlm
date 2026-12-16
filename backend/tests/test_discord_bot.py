"""Run: python3 tests/test_discord_bot.py (from the backend folder). Checks the Discord bot without Discord:
who gets an answer, mention and ping safety, reply splitting, one question at a time per person, and a fake gateway
(identify without the Message Content intent, heartbeats, a reply to a mention, resume after a reconnect, stop on a rejected token)."""
import asyncio, json, os, sys, threading, time
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import discord_bot as d
ok = True
def check(name, cond):
    global ok; ok = ok and bool(cond); print(("PASS " if cond else "FAIL ") + name)

BOT = "111"
def m(**kw):
    base = {"id": "9", "channel_id": "5", "type": 0, "author": {"id": "42"}, "content": "hi", "guild_id": "7", "mentions": []}
    base.update(kw); return base

# ---- who gets an answer
check("a server message that mentions the bot is answered", d.wants_reply(m(content="<@111> hi", mentions=[{"id": "111"}]), BOT))
check("a server message without a mention is ignored", not d.wants_reply(m(), BOT))
check("@everyone alone does not count as a mention", not d.wants_reply(m(content="@everyone hi", mention_everyone=True), BOT))
check("a DM is answered", d.wants_reply(m(guild_id=None), BOT))
check("other bots are ignored", not d.wants_reply(m(guild_id=None, author={"id": "8", "bot": True}), BOT))
check("its own messages are ignored", not d.wants_reply(m(guild_id=None, author={"id": BOT}), BOT))
check("webhooks are ignored", not d.wants_reply(m(guild_id=None, webhook_id="3"), BOT))
check("system messages (joins, pins) are ignored", not d.wants_reply(m(guild_id=None, type=7), BOT))
check("nothing is answered before the bot knows its own id", not d.wants_reply(m(guild_id=None), ""))

# ---- the question
q = d.clean_question("<@111> hey <@!222> and <@&333>‮\x07 what's up", BOT)
check("the bot mention is removed, other mentions made harmless", q == "hey @someone and @someone what's up")
check("a long question is cut", len(d.clean_question("a" * 9000, BOT)) == d.MAX_IN)
check("an empty mention becomes a greeting", d.history(m(content="<@111>"), BOT) == [{"role": "user", "content": "Hi!"}])
h = d.history(m(content="<@111> why?", referenced_message={"author": {"id": BOT}, "content": "Cats sleep a lot."}), BOT)
check("a reply to Xenon carries its earlier message", h == [{"role": "assistant", "content": "Cats sleep a lot."}, {"role": "user", "content": "why?"}])
h = d.history(m(content="<@111> why?", referenced_message={"author": {"id": "42"}, "content": "my text"}), BOT)
check("a reply to someone else carries nothing extra", len(h) == 1)

# ---- replies to Xenon
rx = lambda **kw: m(**{"type": 19, "content": "good", "referenced_message": {"id": "1", "author": {"id": BOT}, "content": "> hey xenon\nhey! how's your day going?"}, **kw})
check("a reply to Xenon counts even without an @", d.wants_reply(rx(), BOT))
check("a reply to someone else still needs an @", not d.wants_reply(m(type=19, content="x", referenced_message={"author": {"id": "8"}, "content": "y"}), BOT))
check("a /xenon answer in the chain becomes the question and the answer", d.history(rx(), BOT) == [{"role": "user", "content": "hey xenon"}, {"role": "assistant", "content": "hey! how's your day going?"}, {"role": "user", "content": "good"}])
check("a reply with the ping off (no text from Discord) is spotted", d.unreadable(rx(content=""), BOT) and not d.unreadable(rx(), BOT) and not d.unreadable(rx(content="", mentions=[{"id": BOT}]), BOT))
pages = {"3": {"id": "3", "author": {"id": "42"}, "content": "<@111> tell me about cats", "message_reference": {"message_id": "2"}},
         "2": {"id": "2", "author": {"id": "8"}, "content": "unrelated", "message_reference": None}}
deep = m(type=19, content="and dogs?", referenced_message={"id": "4", "author": {"id": BOT}, "content": "Cats nap a lot.", "message_reference": {"message_id": "3"}})
hd = d.history(deep, BOT, fetch=lambda i: pages.get(i))
check("the reply chain is followed back, oldest first, roles merged", hd[0] == {"role": "user", "content": "unrelated\ntell me about cats"} and hd[1]["role"] == "assistant" and hd[-1] == {"role": "user", "content": "and dogs?"})
calls = []
d.history(deep, BOT, fetch=lambda i: calls.append(i) or {"id": i, "author": {"id": "42"}, "content": "x", "message_reference": {"message_id": str(int(i) + 10)}})
check("the chain stops after a few hops", len(calls) == d.HOPS - 1)
big = m(type=19, content="q", referenced_message={"author": {"id": BOT}, "content": "z" * 5000})
check("a chain too long for the model's window is left out", d.history(big, BOT) == [{"role": "user", "content": "q"}])
check("Xenon's grey hint is never fed back to the model", d.history(rx(referenced_message={"author": {"id": BOT}, "content": "> hi\nhello\n-# I can't see replies here."}), BOT)[1] == {"role": "assistant", "content": "hello"})
check("the hint is added only where replies can't reach Xenon", d.HIDDEN_NOTE in d.slash_reply("q", "a", note=True)[-1] and d.HIDDEN_NOTE not in d.slash_reply("q", "a")[-1])
check("bot DMs and servers with the bot need no hint", d.bot_sees({"context": 1}) and d.bot_sees({"context": 0, "guild_id": "7", "authorizing_integration_owners": {"0": "7", "1": "42"}}))
check("group chats and servers without the bot get the hint", not d.bot_sees({"context": 2, "authorizing_integration_owners": {"1": "42"}}) and not d.bot_sees({"context": 0, "guild_id": "7", "authorizing_integration_owners": {"1": "42"}}))

# ---- splitting
parts = d.split_reply(("word " * 900).strip())
check("a long reply is split into Discord-sized parts", all(len(p) <= 2000 for p in parts) and len(parts) == 3)
check("a huge reply never floods the channel", len(d.split_reply("x" * 50000)) == d.MAX_PARTS)
check("an empty reply still sends something", d.split_reply("") == ["…"])

# ---- handling (fake REST)
class Resp:
    def __init__(self, code=200, body=None): self.status_code = code; self._b = body or {}
    def json(self): return self._b
class FakeHttp:
    def __init__(self): self.calls = []; self.lock = threading.Lock(); self.limit_once = True
    def request(self, method, url, json=None):
        with self.lock:
            self.calls.append((method, url, json))
            if url.endswith("/messages") and self.limit_once: self.limit_once = False; return Resp(429, {"retry_after": 0.2})
        return Resp(200, {"url": "ws://unused"})
gate = threading.Event()
def slow_reply(key, msgs):
    gate.wait(5); return f"answer for {key}: " + msgs[-1]["content"]
http = FakeHttp(); bot = d.Bot("secret-token-value", slow_reply, http=http, log=lambda *a: None); bot.bot_id = BOT
check("the token never shows in the bot's repr", "secret-token-value" not in repr(bot))
bot.on_message(m(content="<@111> one", mentions=[{"id": BOT}]))
time.sleep(0.3)
bot.on_message(m(id="10", content="<@111> two", mentions=[{"id": BOT}]))
time.sleep(0.5); gate.set(); time.sleep(1.2)
posts = [c for c in http.calls if c[0] == "POST" and c[1].endswith("/messages")]
bodies = [c[2] for c in posts]
check("typing is shown while the model writes", any(c[1].endswith("/typing") for c in http.calls))
check("a second question from the same person waits its turn", any("One question at a time" in b["content"] for b in bodies))
ans = [b for b in bodies if b["content"].startswith("answer for dc:42: one")]
check("the answer is sent (after a 429 retry) and keyed on the Discord user id", len(ans) == 1)
check("the answer replies to the question", ans and ans[0]["message_reference"]["message_id"] == "9")
check("replies can never ping anyone else", all(b["allowed_mentions"] == {"parse": [], "replied_user": True} for b in bodies))
check("all slots are released", bot.waiting == 0 and not bot.busy)
bot.waiting = d.QUEUE_MAX; n0 = len(http.calls)
bot.on_message(m(id="11", author={"id": "43"}, content="<@111> hi", mentions=[{"id": BOT}])); time.sleep(0.3)
check("a full queue answers 'try again' instead of piling up", any("a lot of people" in (c[2] or {}).get("content", "") for c in http.calls[n0:]) and bot.waiting == d.QUEUE_MAX)
bot.waiting = 0
def boom(key, msgs): raise RuntimeError("internal detail")
bot2 = d.Bot("t", boom, http=FakeHttp(), log=lambda *a: None); bot2.bot_id = BOT; bot2.http.limit_once = False
bot2.on_message(m(guild_id=None)); time.sleep(0.5)
sent = [c[2]["content"] for c in bot2.http.calls if c[1].endswith("/messages")]
check("an error gives a plain message, no internals", sent == ["Something went wrong. Try again."] and bot2.waiting == 0)

h7 = FakeHttp(); h7.limit_once = False; b7 = d.Bot("t", lambda k, ms: "nope", http=h7, log=lambda *a: None); b7.bot_id = BOT
b7.on_message(rx(id="700", content="")); time.sleep(0.4)
sent7 = [c[2]["content"] for c in h7.calls if c[1].endswith("/messages")]
check("a ping-off reply gets a short how-to instead of a guessed answer", len(sent7) == 1 and "ping" in sent7[0])

# ---- /xenon
def inter(uid="42", prompt="what is a cat", guild=True, **kw):
    base = {"id": "77", "token": "itok", "application_id": "555", "type": 2, "data": {"name": "xenon", "options": [{"name": "prompt", "type": 3, "value": prompt}]}}
    base.update({"member": {"user": {"id": uid}}, "guild_id": "7"} if guild else {"user": {"id": uid}}); base.update(kw); return base
c = d.COMMAND
check("/xenon installs for servers and people, and works in servers, the bot's DMs and other chats", c["integration_types"] == [0, 1] and c["contexts"] == [0, 1, 2])
check("/xenon has one required prompt, capped at 1,500 characters", c["options"][0]["required"] and c["options"][0]["max_length"] == d.MAX_IN)
check("the person is found in a server and in a DM", d.slash_user(inter()) == "42" and d.slash_user(inter(guild=False)) == "42")
check("other commands and empty prompts are ignored", d.slash_prompt(inter(data={"name": "other"})) == "" and d.slash_prompt(inter(prompt="   ")) == "")
check("mentions in the prompt are made harmless", d.slash_prompt(inter(prompt="hi <@99> <@&5>")) == "hi @someone @someone")
parts = d.slash_reply("x" * 500, "answer")
check("the reply quotes the question briefly, then answers", parts[0].startswith("> ") and parts[0].endswith("answer") and len(parts[0].split("\n")[0]) < 210)
check("a long slash reply stays under Discord's limit", all(len(p) <= 2000 for p in d.slash_reply("q", "w " * 3000)))
gate2 = threading.Event(); seen_keys = []
def slow2(key, msgs):
    seen_keys.append((key, msgs)); gate2.wait(5); return "Cats are small mammals."
h4 = FakeHttp(); h4.limit_once = False; b4 = d.Bot("t", slow2, http=h4, log=lambda *a: None); b4.bot_id = BOT
b4.on_interaction(inter()); time.sleep(0.3)
b4.on_interaction(inter(id="78", prompt="again")); time.sleep(0.3)
cb = [c for c in h4.calls if c[1].endswith("/itok/callback")]
check("Discord gets an instant 'thinking' answer", any(c[2] == {"type": 5} for c in cb))
check("a second /xenon while busy gets a private note", any(c[2]["type"] == 4 and c[2]["data"]["flags"] == 64 and "One question" in c[2]["data"]["content"] for c in cb))
gate2.set(); time.sleep(0.8)
ed = [c for c in h4.calls if c[0] == "PATCH" and c[1].endswith("/webhooks/555/itok/messages/@original")]
check("the thinking message is filled in with the answer", len(ed) == 1 and "Cats are small mammals." in ed[0][2]["content"] and ed[0][2]["allowed_mentions"] == {"parse": []})
check("the limit is keyed on the Discord user id and search stays off", seen_keys[0][0] == "dc:42" and seen_keys[0][1] == [{"role": "user", "content": "what is a cat"}])
check("slots are released after a slash reply", b4.waiting == 0 and not b4.busy)
class Refuse(FakeHttp):
    def request(self, method, url, json=None):
        self.calls.append((method, url, json)); return Resp(404 if url.endswith("/callback") else 200)
h5 = Refuse(); b5 = d.Bot("t", lambda k, m: "x", http=h5, log=lambda *a: None)
b5.on_interaction(inter()); time.sleep(0.5)
check("an expired interaction frees its slot and runs no model", b5.waiting == 0 and not b5.busy and not any(c[0] == "PATCH" for c in h5.calls))
b5.waiting = d.QUEUE_MAX; b5.on_interaction(inter(id="79", uid="50")); time.sleep(0.3)
check("a full queue answers /xenon privately", any((c[2] or {}).get("data", {}).get("flags") == 64 for c in h5.calls) and b5.waiting == d.QUEUE_MAX)

# ---- one answer per message, even with two copies of the server connected (a restart overlaps them)
leader = {"who": "new"}
def mk(name):
    h = FakeHttp(); h.limit_once = False
    b = d.Bot("t", lambda k, m: f"from {name}", http=h, log=lambda *a: None, lease=lambda: leader["who"] == name); b.bot_id = BOT; return b, h
old_b, old_h = mk("old"); new_b, new_h = mk("new")
msg = m(id="500", guild_id=None, content="hey")
old_b.on_message(msg); new_b.on_message(msg); time.sleep(0.6)
sent_old = [c for c in old_h.calls if c[1].endswith("/messages")]; sent_new = [c for c in new_h.calls if c[1].endswith("/messages")]
check("only the copy holding the lease replies to a message", len(sent_new) == 1 and not sent_old)
check("the quiet copy shows no typing and frees its slot", not any(c[1].endswith("/typing") for c in old_h.calls) and old_b.waiting == 0)
old_b.on_interaction(inter(id="900")); new_b.on_interaction(inter(id="900")); time.sleep(0.6)
check("only the lease holder answers /xenon", any(c[1].endswith("/callback") for c in new_h.calls) and not any(c[1].endswith("/callback") for c in old_h.calls) and old_b.waiting == 0 and not old_b.busy)
n0 = len(new_h.calls); new_b.on_message(msg); time.sleep(0.4)
check("the same message delivered twice is answered once", len(new_h.calls) == n0)
def broken(): raise RuntimeError("storage down")
b6 = d.Bot("t", lambda k, m: "ok", http=FakeHttp(), log=lambda *a: None, lease=broken); b6.bot_id = BOT; b6.http.limit_once = False
b6.on_message(m(id="501", guild_id=None)); time.sleep(0.5)
check("if the lease check fails, it still answers", any(c[1].endswith("/messages") for c in b6.http.calls))

# ---- the lease itself (taken out of app.py, run against a fake storage)
src2 = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app.py"), encoding="utf-8").read()
lcode = src2[src2.index('BOT_BUCKET = "bot-state"'):src2.index("def _lease_beat():")]
class Store:
    def __init__(self): self.obj = None; self.bucket = False
    def post(self, url, json=None, content=None, headers=None):
        if url.endswith("/bucket"): self.bucket = True; return Resp(200)
        assert headers.get("x-upsert") == "true"; self.obj = content; return Resp(200)
    def get(self, url, headers=None):
        return Resp(200, __import__("json").loads(self.obj)) if self.obj else Resp(400)
store = Store()
def copy(me):
    env = dict(SUPABASE_URL="https://x", secrets=__import__("secrets"), http=store, json=__import__("json"), time=time, _admin_headers=lambda: {"apikey": "k"})
    exec(lcode, env); env["_LEASE"]["me"] = me; return env
A = copy("a"); B = copy("b")
A["_lease_write"]()
check("the first copy holds the lease", A["_lease_mine"]() and not B["_lease_mine"]())
B["_lease_write"]()
check("a newer copy takes over and the old one goes quiet", B["_lease_mine"]() and not A["_lease_mine"]())
store.obj = __import__("json").dumps({"id": "b", "at": time.time() - 400})
check("a lease abandoned for minutes is taken over", A["_lease_mine"]() and not B["_lease_mine"]())
store.obj = None
check("a missing lease is claimed", B["_lease_mine"]() and store.bucket)

# ---- fake gateway
import websockets, websockets.exceptions
seen = {"identify": None, "resume": None, "beats": 0, "conns": 0}
async def gateway(ws):
    seen["conns"] += 1; n = seen["conns"]
    await ws.send(json.dumps({"op": 10, "d": {"heartbeat_interval": 300}}))
    first = json.loads(await ws.recv())
    async def reader():
        try:
            async for raw in ws:
                e = json.loads(raw)
                if e["op"] == 1:
                    seen["beats"] += 1
                    if n != 3: await ws.send(json.dumps({"op": 11}))     # the third link never acknowledges: the bot must drop it
        except websockets.exceptions.ConnectionClosed: pass
    rt = asyncio.create_task(reader())
    if n == 1:
        seen["identify"] = first
        await ws.send(json.dumps({"op": 0, "s": 1, "t": "READY", "d": {"user": {"id": BOT}, "application": {"id": "555"}, "session_id": "sess1", "resume_gateway_url": f"ws://127.0.0.1:{PORT}"}}))
        await ws.send(json.dumps({"op": 0, "s": 2, "t": "MESSAGE_CREATE", "d": m(guild_id=None, content="ping")}))
        await ws.send(json.dumps({"op": 0, "t": "INTERACTION_CREATE", "d": inter(id="80", uid="61")}))
        await asyncio.sleep(1.0)
        await ws.send(json.dumps({"op": 7, "d": None}))
    elif n == 2:
        seen["resume"] = first
        await ws.send(json.dumps({"op": 0, "s": 3, "t": "RESUMED", "d": {}}))
        await asyncio.sleep(0.3); await ws.close(4000)
    elif n == 4:
        seen["after_dead"] = first; await ws.close(4004)
    await asyncio.sleep(2); rt.cancel()
async def main():
    global PORT
    srv = await websockets.serve(gateway, "127.0.0.1", 0); PORT = srv.sockets[0].getsockname()[1]
    h3 = FakeHttp(); h3.limit_once = False
    b = d.Bot("tok", lambda k, ms: "pong", http=h3, gateway=f"ws://127.0.0.1:{PORT}", log=lambda *a: None)
    await asyncio.wait_for(b.run(), 20)
    srv.close(); return b, h3
b, h3 = asyncio.run(main())
idf = seen["identify"] or {}
check("identify asks only for server and DM messages (no Message Content intent)", idf.get("op") == 2 and idf["d"]["intents"] == 4608 and not idf["d"]["intents"] & (1 << 15))
check("heartbeats are sent and acknowledged", seen["beats"] >= 2)
time.sleep(0.3)
check("a DM through the gateway gets a reply", any(isinstance(c[2], dict) and c[2].get("content") == "pong" for c in h3.calls))
check("/xenon is registered once on connect, for app 555", [c[1] for c in h3.calls if c[0] == "PUT"] == [d.API + "/applications/555/commands"])
check("/xenon through the gateway is answered", any(c[0] == "PATCH" and "pong" in c[2].get("content", "") for c in h3.calls))
rs = seen["resume"] or {}
check("after Discord asks for a reconnect, it resumes the same session", rs.get("op") == 6 and rs["d"]["session_id"] == "sess1" and rs["d"]["seq"] == 2)
check("a dead link (no heartbeat answers) is dropped and resumed", (seen.get("after_dead") or {}).get("op") == 6)
check("a rejected token (4004) stops it instead of looping", seen["conns"] == 4)

# ---- the app's reply function (taken out of app.py, run with stand-ins)
import re, threading as th
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app.py"), encoding="utf-8").read()
code = src[src.index("DISCORD_MAX_REPLY = "):src.index('BOT_BUCKET = "bot-state"')]
class Eng:
    lock = th.Lock(); out = "<think>plan</think>Hello there!"
    def respond(self, msgs, ctx, web, level, search_fn, stop_ev, max_reply, temperature):
        self.args = (msgs, ctx, web, max_reply); yield ("status", ""); yield ("delta", self.out); yield ("end", {})
hits = {}
def rate_ok(k): hits[k] = hits.get(k, 0) + 1; return hits[k] <= 2
env = dict(os=os, re=re, threading=th, OFFLINE=False, ENGINE=Eng(), MAX_REPLY=512, _rate_ok=rate_ok, _x3_context=lambda n, t, p: {"tz": t},
           _dedupe_loop=lambda t: t, _fix_tags=lambda t: t)
exec(code, env); f = env["_discord_reply"]; E = env["ENGINE"]
check("the app's reply hides the model's thinking", f("dc:1", [{"role": "user", "content": "hi"}]) == "Hello there!")
check("web search stays off and the reply length is capped", E.args[2] is False and E.args[3] == 160 and E.args[1]["tz"] == "UTC")
E.out = "Web search is off right now, so I can't look that up. You can turn it on in the + menu (Web search) and ask again."
check("the app-only '+ menu' hint is reworded for Discord", "+ menu" not in f("dc:1", [{"role": "user", "content": "news?"}]))
check("the hourly limit applies per Discord user", "hourly limit" in f("dc:1", []) and f("dc:2", []) != "")
env["OFFLINE"] = True
check("offline answers plainly", "isn't available" in f("dc:3", []))
sys.exit(0 if ok else 1)
