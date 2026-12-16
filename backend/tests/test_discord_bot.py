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
        await ws.send(json.dumps({"op": 0, "s": 1, "t": "READY", "d": {"user": {"id": BOT}, "session_id": "sess1", "resume_gateway_url": f"ws://127.0.0.1:{PORT}"}}))
        await ws.send(json.dumps({"op": 0, "s": 2, "t": "MESSAGE_CREATE", "d": m(guild_id=None, content="ping")}))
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
check("a DM through the gateway gets a reply", any((c[2] or {}).get("content") == "pong" for c in h3.calls))
rs = seen["resume"] or {}
check("after Discord asks for a reconnect, it resumes the same session", rs.get("op") == 6 and rs["d"]["session_id"] == "sess1" and rs["d"]["seq"] == 2)
check("a dead link (no heartbeat answers) is dropped and resumed", (seen.get("after_dead") or {}).get("op") == 6)
check("a rejected token (4004) stops it instead of looping", seen["conns"] == 4)

# ---- the app's reply function (taken out of app.py, run with stand-ins)
import re, threading as th
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app.py"), encoding="utf-8").read()
code = src[src.index("DISCORD_MAX_REPLY = "):src.index('if os.environ.get("DISCORD_BOT_TOKEN"')]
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
