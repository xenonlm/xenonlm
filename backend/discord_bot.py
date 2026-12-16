"""Xenon on Discord: answers @mentions, DMs and the /xenon command (which also works in other DMs and group chats when a person installs the app). A plain gateway client (no discord.py), run in one background thread of the Space.
Needs only the non-privileged intents GUILD_MESSAGES and DIRECT_MESSAGES: Discord still sends the text of messages that mention the bot and of DMs.
The token comes from the DISCORD_BOT_TOKEN secret and is never logged. Replies go through reply_fn(key, msgs) -> str, the same engine and limits as the app."""
import asyncio, collections, json, random, re, threading, time
from concurrent.futures import ThreadPoolExecutor
import httpx

API = "https://discord.com/api/v10"
INTENTS = (1 << 9) | (1 << 12)                     # GUILD_MESSAGES | DIRECT_MESSAGES (no Message Content intent)
FATAL = {4004, 4010, 4011, 4012, 4013, 4014}       # bad token, bad shard, sharding needed, bad version, bad or disallowed intents: retrying cannot help
MAX_IN = 1500                                       # characters of one question that reach the model
MAX_OUT = 1900                                      # Discord allows 2000 per message; keep a margin
MAX_PARTS = 3                                       # a reply never floods a channel with more than this many messages
QUEUE_MAX = 12                                      # questions waiting at once, across everyone; more are told to try again
NO_PINGS = {"parse": [], "replied_user": True}      # a reply can never ping @everyone, @here, a role or another user

def clean_question(content: str, bot_id: str) -> str:
    """the question without the bot's mention, with other mentions made harmless, cut to size"""
    t = re.sub(rf"<@!?{re.escape(bot_id)}>", " ", content or "")
    t = re.sub(r"<@[!&]?\d+>", "@someone", t)
    t = re.sub(r"[​-‏‪-‮⁦-⁩\x00-\x08\x0b-\x1f]", "", t)
    return re.sub(r"[ \t]+", " ", t).strip()[:MAX_IN]

def wants_reply(msg: dict, bot_id: str) -> bool:
    """a person's DM, or a server message that mentions the bot directly (never @everyone or a role)"""
    a = msg.get("author") or {}
    if not bot_id or a.get("bot") or a.get("system") or str(a.get("id")) == bot_id or msg.get("webhook_id"): return False
    if msg.get("type") not in (0, 19): return False                      # plain messages and replies only
    if not msg.get("guild_id"): return True
    return any(str(u.get("id")) == bot_id for u in (msg.get("mentions") or []))

def history(msg: dict, bot_id: str) -> list:
    """the question, plus Xenon's own earlier message when the person replied to it (a one-step follow-up)"""
    q = clean_question(msg.get("content", ""), bot_id) or "Hi!"
    ref = msg.get("referenced_message") or {}
    if str((ref.get("author") or {}).get("id")) == bot_id and ref.get("content"):
        return [{"role": "assistant", "content": ref["content"][:MAX_OUT]}, {"role": "user", "content": q}]
    return [{"role": "user", "content": q}]

def split_reply(text: str) -> list:
    """Discord-sized parts, cut at a line break or space where possible"""
    text = (text or "").strip() or "…"; out = []
    while text and len(out) < MAX_PARTS:
        if len(text) <= MAX_OUT: out.append(text); break
        cut = max(text.rfind("\n", 0, MAX_OUT), text.rfind(" ", 0, MAX_OUT))
        cut = cut if cut > MAX_OUT // 2 else MAX_OUT
        out.append(text[:cut].rstrip()); text = text[cut:].lstrip()
    return out

COMMAND = {"name": "xenon", "type": 1, "description": "Ask Xenon anything",
           "integration_types": [0, 1], "contexts": [0, 1, 2],             # server and user installs; servers, the bot's DMs, other DMs and group chats
           "options": [{"type": 3, "name": "prompt", "description": "What you want to ask", "required": True, "min_length": 1, "max_length": MAX_IN}]}

def slash_user(inter: dict) -> str:
    """the person who ran the command: member.user in a server, user elsewhere"""
    u = (inter.get("member") or {}).get("user") or inter.get("user") or {}
    return str(u.get("id", ""))

def slash_prompt(inter: dict) -> str:
    d = inter.get("data") or {}
    if inter.get("type") != 2 or d.get("name") != "xenon": return ""
    v = next((o.get("value") for o in d.get("options") or [] if o.get("name") == "prompt"), "")
    return clean_question(v if isinstance(v, str) else "", "0")

def slash_reply(prompt: str, answer: str) -> list:
    """the question as a short quote (others only see "used /xenon"), then the answer, in Discord-sized parts"""
    q = re.sub(r"\s+", " ", prompt).strip()
    q = q if len(q) <= 200 else q[:200].rsplit(" ", 1)[0] + " …"
    return split_reply(f"> {q}\n{(answer or '').strip() or '…'}")

class Bot:
    def __init__(self, token: str, reply_fn, http=None, gateway=None, log=print):
        self._tok = token.strip(); self.reply_fn = reply_fn; self.log = log
        self.http = http or httpx.Client(timeout=15, headers={"Authorization": f"Bot {self._tok}", "User-Agent": "DiscordBot (https://xenonlm.com, 1)"})
        self.gateway = gateway; self.bot_id = ""; self.seq = None; self.session = None; self.resume_url = None
        self.pool = ThreadPoolExecutor(max_workers=2); self.waiting = 0; self.wlock = threading.Lock(); self.stopped = False; self.registered = False
        self.busy = collections.Counter()               # questions in flight per person: one at a time

    def __repr__(self): return "Bot()"                  # never show the token in a log or traceback

    # ---------------- REST
    def _rest(self, method, path, body=None):
        for _ in range(3):
            try: r = self.http.request(method, API + path, json=body)
            except httpx.HTTPError: time.sleep(1); continue
            if r.status_code == 429:
                try: wait = float(r.json().get("retry_after", 1))
                except Exception: wait = 1.0
                time.sleep(min(max(wait, 0.2), 10)); continue
            return r
        return None

    def _typing_loop(self, channel, done: threading.Event):
        while not done.is_set():
            self._rest("POST", f"/channels/{channel}/typing")
            done.wait(8)                                   # Discord shows typing for about 10 s per call

    def _send(self, channel, reply_to, text):
        for i, part in enumerate(split_reply(text)):
            body = {"content": part, "allowed_mentions": NO_PINGS}
            if i == 0 and reply_to: body["message_reference"] = {"message_id": reply_to, "fail_if_not_exists": False}
            self._rest("POST", f"/channels/{channel}/messages", body)

    def handle(self, msg: dict):
        """runs in a worker thread: typing while Nano writes, then the reply"""
        user = str((msg.get("author") or {}).get("id", "")); ch = str(msg.get("channel_id", ""))
        if not user.isdigit() or not ch.isdigit():
            with self.wlock: self.waiting -= 1
            return
        key = "dc:" + user; took = False
        try:
            with self.wlock:
                if not self.busy[key]: self.busy[key] += 1; took = True
            if not took: return self._send(ch, msg.get("id"), "One question at a time, please. I'm still on your last one.")
            done = threading.Event(); threading.Thread(target=self._typing_loop, args=(ch, done), daemon=True).start()
            try: text = self.reply_fn(key, history(msg, self.bot_id))
            except Exception as e:
                self.log("discord reply error:", type(e).__name__); text = "Something went wrong. Try again."
            finally: done.set()
            self._send(ch, msg.get("id"), text)
        finally:
            with self.wlock:
                if took: self.busy[key] -= 1
                if self.busy[key] <= 0: self.busy.pop(key, None)
                self.waiting -= 1

    def on_message(self, msg: dict):
        if not wants_reply(msg, self.bot_id): return
        with self.wlock:
            full = self.waiting >= QUEUE_MAX
            if not full: self.waiting += 1
        if full: self.pool.submit(self._send, str(msg.get("channel_id", "")), msg.get("id"), "I'm answering a lot of people right now. Try again in a minute.")
        else: self.pool.submit(self.handle, msg)

    # ---------------- /xenon (works wherever the app is installed: servers, DMs, group chats)
    def register(self, app_id: str):
        """creates or updates /xenon globally (a bulk overwrite: it is the bot's only command)"""
        r = self._rest("PUT", f"/applications/{app_id}/commands", [COMMAND])
        self.log("discord: /xenon", "registered" if r is not None and r.status_code == 200 else f"not registered ({getattr(r, 'status_code', 'no answer')})")

    def _callback(self, inter, body):
        return self._rest("POST", f"/interactions/{inter['id']}/{inter['token']}/callback", body)

    def _private(self, inter, text):                           # only the person who ran the command sees it
        self._callback(inter, {"type": 4, "data": {"content": text, "flags": 64, "allowed_mentions": {"parse": []}}})

    def handle_slash(self, inter: dict, key: str, prompt: str):
        """runs in a worker thread, after the 'thinking' reply: Nano writes, then the reply is filled in"""
        app, tok = str(inter.get("application_id", "")), str(inter.get("token", ""))
        try:
            try: text = self.reply_fn(key, [{"role": "user", "content": prompt}])
            except Exception as e:
                self.log("discord reply error:", type(e).__name__); text = "Something went wrong. Try again."
            parts = slash_reply(prompt, text)
            self._rest("PATCH", f"/webhooks/{app}/{tok}/messages/@original", {"content": parts[0], "allowed_mentions": {"parse": []}})
            for part in parts[1:]: self._rest("POST", f"/webhooks/{app}/{tok}", {"content": part, "allowed_mentions": {"parse": []}})
        finally:
            with self.wlock:
                self.busy[key] -= 1
                if self.busy[key] <= 0: self.busy.pop(key, None)
                self.waiting -= 1

    def on_interaction(self, inter: dict):
        """answers within Discord's 3 seconds: a private note when it can't take the question, otherwise 'Xenon is thinking…'"""
        user = slash_user(inter); prompt = slash_prompt(inter)
        if not user.isdigit() or not prompt or not inter.get("id") or not inter.get("token"): return
        key = "dc:" + user
        with self.wlock:
            if self.busy[key]: why = "One question at a time, please. I'm still on your last one."
            elif self.waiting >= QUEUE_MAX: why = "I'm answering a lot of people right now. Try again in a minute."
            else: why = None; self.busy[key] += 1; self.waiting += 1
        if why: return threading.Thread(target=self._private, args=(inter, why), daemon=True).start()
        def go():
            r = self._callback(inter, {"type": 5})
            if r is None or r.status_code >= 300:                   # too late or refused: nothing to fill in
                with self.wlock:
                    self.busy[key] -= 1
                    if self.busy[key] <= 0: self.busy.pop(key, None)
                    self.waiting -= 1
                return
            self.pool.submit(self.handle_slash, inter, key, prompt)
        threading.Thread(target=go, daemon=True).start()            # outside the worker pool, so a busy model never delays the 3-second answer

    # ---------------- gateway
    async def _connect(self, url):
        import websockets
        return await websockets.connect(url, max_size=2 ** 22, open_timeout=20, ping_interval=None, close_timeout=5)

    def _gateway_url(self):
        if self.gateway: return self.gateway
        r = self._rest("GET", "/gateway/bot")
        if r is None or r.status_code == 401: raise PermissionError("token rejected")
        return r.json()["url"]

    async def _session(self):
        """one connection: Hello, Identify or Resume, heartbeats, events. Returns when it should reconnect; raises PermissionError when it must stop."""
        resuming = bool(self.session and self.resume_url)
        base = self.resume_url if resuming else await asyncio.to_thread(self._gateway_url)
        ws = await self._connect(base.rstrip("/") + "/?v=10&encoding=json")
        try:
            hello = json.loads(await asyncio.wait_for(ws.recv(), 30))
            beat = hello["d"]["heartbeat_interval"] / 1000.0; acked = {"ok": True}
            if resuming: await ws.send(json.dumps({"op": 6, "d": {"token": self._tok, "session_id": self.session, "seq": self.seq}}))
            else: await ws.send(json.dumps({"op": 2, "d": {"token": self._tok, "intents": INTENTS, "properties": {"os": "linux", "browser": "xenon", "device": "xenon"}}}))
            async def heart():
                await asyncio.sleep(beat * random.random())
                while True:
                    if not acked["ok"]: await ws.close(4000); return         # no answer to the last heartbeat: the link is dead
                    acked["ok"] = False; await ws.send(json.dumps({"op": 1, "d": self.seq}))
                    await asyncio.sleep(beat)
            hb = asyncio.create_task(heart())
            import websockets.exceptions as wse
            try:
                async for raw in ws:
                    ev = json.loads(raw); op = ev.get("op")
                    if ev.get("s") is not None: self.seq = ev["s"]
                    if op == 0:
                        t, d = ev.get("t"), ev.get("d") or {}
                        if t == "READY":
                            self.bot_id = str(d["user"]["id"]); self.session = d["session_id"]; self.resume_url = d.get("resume_gateway_url")
                            self.log("discord: connected")
                            app_id = str((d.get("application") or {}).get("id", ""))
                            if app_id.isdigit() and not self.registered:
                                self.registered = True; threading.Thread(target=self.register, args=(app_id,), daemon=True).start()
                        elif t == "RESUMED": self.log("discord: resumed")
                        elif t == "MESSAGE_CREATE": self.on_message(d)
                        elif t == "INTERACTION_CREATE": self.on_interaction(d)
                    elif op == 11: acked["ok"] = True
                    elif op == 1: await ws.send(json.dumps({"op": 1, "d": self.seq}))
                    elif op == 7: return                                    # Discord asks for a reconnect: resume
                    elif op == 9:                                           # invalid session: resume only if Discord says it can be
                        if not ev.get("d"): self.session = self.resume_url = None; self.seq = None
                        await asyncio.sleep(1 + 4 * random.random()); return
            except wse.ConnectionClosed: pass                              # Discord closes with its own codes (4000+): read below
            finally: hb.cancel()
            code = ws.close_code
            if code in FATAL: raise PermissionError(f"gateway closed {code}")
            if code in (4007, 4009): self.session = self.resume_url = None; self.seq = None   # bad seq or timed out: start a new session
        finally:
            try: await ws.close()
            except Exception: pass

    async def run(self):
        delay = 1.0
        while not self.stopped:
            t0 = time.monotonic()
            try: await self._session()
            except PermissionError as e: self.log("discord: stopped,", str(e)); return
            except Exception as e: self.log("discord: link lost,", type(e).__name__)
            if time.monotonic() - t0 > 60: delay = 1.0                       # it was up for a while: reconnect quickly
            await asyncio.sleep(delay + random.random()); delay = min(delay * 2, 60)

def start(token: str, reply_fn, log=print):
    """starts the bot in a daemon thread; does nothing without a token"""
    if not (token or "").strip(): return None
    bot = Bot(token, reply_fn, log=log)
    threading.Thread(target=lambda: asyncio.run(bot.run()), name="discord", daemon=True).start()
    return bot
