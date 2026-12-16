"""Xenon-Nano fast engine: the same 154M model, run by CTranslate2 (8-bit weights, fused CPU kernels, no Python in the per-token loop).
Same interface as engine_nano.Engine (tok, lock, render, count, warm, respond), so the app code is shared. If anything fails to load, app.py falls back to the PyTorch engine."""
import os, re, json, time, threading
_THINK = re.compile(r"<think>[\s\S]*?(?:</think>|$)")
from tokenizers import Tokenizer

END_TOKENS = ["<|im_end|>", "<|endoftext|>", "<|im_start|>"]

# "what time is it" / "what's the date" / "what day is it (in Tokyo)": answered exactly from the clock, never guessed by the model
_ASK_CLOCK = re.compile(r"^\s*(?:hey|hi|ok|so|xenon)?[\s,]*(?:(?:can|could) you (?:tell me )?|do you know |tell me )?(?:what(?:'s| is)|whats)\s+(?:the\s+)?(?:current\s+)?(time|date|day)(?:\s+(?:is it|it is|today|now|right now))*(?:\s+(?:in|at)\s+([a-z .'-]{2,40}?))?(?:\s+(?:now|right now|today))?\s*[?.!]*\s*$"
                        r"|^\s*(?:(?:can|could) you (?:tell me )?|do you know |tell me )?(?:what\s+)?(time|day)\s+(?:is\s+it|it\s+is)(?:\s+(?:in|at)\s+([a-z .'-]{2,40}?))?(?:\s+(?:now|right now|today))?\s*[?.!]*\s*$"
                        r"|^\s*(?:what(?:'s| is)\s+)?(today'?s\s+date|the\s+date\s+today)\s*[?.!]*\s*$", re.I)
def clock_answer(text, ctx):
    """-> an exact one-line answer for a plain time/date question, else None. Uses the server clock and the person's (validated) time zone."""
    m = _ASK_CLOCK.match(str(text or "")[:120])
    if not m or not re.search(r"\b(the|is it|it is|now|today|current)\b|today's", m.group(0), re.I): return None     # "what is time?" is a question about time, not the clock
    place = (m.group(2) or m.group(4) or "").strip()
    if place:
        import search
        r = search.clock_result(f"time in {place}")
        return r[0]["snippet"] if r else None                                            # unknown place: let the model (or a search) handle it
    from datetime import datetime
    from zoneinfo import ZoneInfo
    try: zi = ZoneInfo(str((ctx or {}).get("tz") or "UTC"))
    except Exception: zi = ZoneInfo("UTC")
    now = datetime.now(zi); what = (m.group(1) or m.group(3) or m.group(5) or "").lower()
    day = f"{now.strftime('%A')}, {now.day} {now.strftime('%B %Y')}"
    return f"It's {day}." if ("date" in what or what == "day") else f"It's {now.strftime('%I:%M %p').lstrip('0')} on {day}."

class _Tok:
    """just enough of a transformers tokenizer for the app: tok(text, add_special_tokens=False)['input_ids']"""
    def __init__(self, t): self.t = t
    def __call__(self, text, add_special_tokens=False): return {"input_ids": self.t.encode(text).ids}

class Engine:
    def __init__(self, model_dir, ct2_dir, threads=8, compute="int8", temp=None, rep=None, calc=False):
        import ctranslate2
        self.t = Tokenizer.from_file(os.path.join(model_dir, "tokenizer.json")); self.tok = _Tok(self.t)
        cfg = json.load(open(os.path.join(model_dir, "config.json"))); self.ctx = int(cfg.get("ctx", 1024))
        self.search = bool(cfg.get("search", False))                                          # model trained on the search format (system "search: on/off" line + <search> turns)
        self.calc = calc                                                                      # answer plain arithmetic exactly (the 412M only)
        self.rep = float(os.environ.get("XENON_REP", "1.1")) if rep is None else float(rep)                                  # repetition penalty (1 = off)
        self.temp = float(os.environ.get("XENON_TEMP", "0.7")) if temp is None else float(temp)                                # sampling temperature: lower = steadier, higher = more varied
        self.g = ctranslate2.Generator(ct2_dir, device="cpu", compute_type=compute, inter_threads=1, intra_threads=threads)
        self.lock = threading.Lock()
        n = sum(1 for _ in self._steps(self.t.encode("<|im_start|>user\nhi<|im_end|>\n<|im_start|>assistant\n").ids, 3))     # the very same call a chat makes: fails here, not in a user's chat
        if n < 1: raise RuntimeError("CT2 self-test produced no tokens")
        print(f"nano CT2 engine ready | compute {compute} | threads {threads} | ctx {self.ctx}", flush=True)
    def _steps(self, ids, budget):
        return self.g.generate_tokens([self.t.id_to_token(i) for i in ids], max_length=budget, sampling_topk=40, sampling_temperature=self.temp, repetition_penalty=self.rep, end_token=END_TOKENS)
    # the model's own chat format, exactly as in training (no persona prompt: the personality is in the weights)
    def render(self, msgs, tools=None, think=False, web=None):
        head = f"<|im_start|>system\nsearch: {'on' if web else 'off'}<|im_end|>\n" if web is not None else ""     # only for models trained with it
        s = "".join(f"<|im_start|>{m['role']}\n{(_THINK.sub('', m['content']) if m['role'] == 'assistant' else m['content']).strip()}<|im_end|>\n" for m in msgs if m["role"] in ("user", "assistant", "search"))
        return head + s + "<|im_start|>assistant\n"
    def count(self, text): return len(self.t.encode(text).ids)
    def warm(self):
        try:
            with self.lock:
                t0 = time.perf_counter(); list(self.respond([{"role": "user", "content": "hi"}], {}, False, "mid", None, threading.Event(), max_reply=24)); print(f"nano warm: {time.perf_counter() - t0:.1f}s", flush=True)
        except Exception as e: print("nano warm failed:", repr(e)[:120], flush=True)
    def _fit(self, hist, keep, web):
        """drop the oldest turns until the prompt leaves `keep` tokens for the reply"""
        ids = self.t.encode(self.render(hist, web=web)).ids
        lu = max((i for i, m in enumerate(hist) if m["role"] == "user"), default=0)       # never drop the user's latest question (or what comes after it)
        while len(ids) > self.ctx - keep and lu > 0:
            hist = hist[1:]; lu -= 1; ids = self.t.encode(self.render(hist, web=web)).ids
        return hist, ids
    def _run(self, ids, budget, stop_ev, until=None):
        """yields the decoded text so far after every token; stops on an end token, the stop button, or `until`"""
        gen = []; t0 = time.perf_counter(); first = None; seen = 0; steps = self._steps(ids, budget)
        try:
            for st in steps:
                seen += 1
                if stop_ev.is_set() or st.token_id in (0, 1, 2): break                           # stop button, or an end token (never shown)
                if first is None: first = time.perf_counter()
                gen.append(st.token_id); text = self.t.decode(gen)
                if not text.endswith("\ufffd"): yield text
                if until and until in text: break
        finally:
            close = getattr(steps, "close", None)
            if close: close()                                                                   # stops the generation if the page left or the user pressed stop
        dt = time.perf_counter() - t0; ttft = (first - t0) if first else dt
        self.gen_n = getattr(self, "gen_n", 0) + len(gen); self.decode_n = getattr(self, "decode_n", 0) + max(0, seen - 1); self.decode_s = getattr(self, "decode_s", 0.0) + max(0.0, dt - ttft)     # for an honest tok/s, however short the reply
        print(f"nano reply: {len(gen)} tokens in {dt:.2f}s | first token {ttft * 1000:.0f} ms | decode {max(0, seen - 1) / max(1e-6, dt - ttft):.0f} tok/s | prompt {len(ids)} tokens", flush=True)
        yield self.t.decode(gen)
    def respond(self, hist, ctx, web_on, level, search_fn, stop_ev, max_reply=160, temperature=0.3):
        self.decode_n = 0; self.decode_s = 0.0; self.gen_n = 0
        if hist and hist[-1]["role"] == "user":
            ans = clock_answer(hist[-1]["content"], ctx)
            if ans: yield ("delta", ans); yield ("end", {"searched": None}); return
        if self.calc and hist and hist[-1]["role"] == "user":
            import calc
            ans = calc.answer(hist[-1]["content"])
            if ans: yield ("delta", ans); yield ("end", {"searched": None}); return
        web = bool(web_on) if self.search else None; can = bool(web and search_fn)
        hist, ids = self._fit(hist, min(int(max_reply), self.ctx // 2), web)
        budget = min(int(max_reply), self.ctx - len(ids) - 1)
        if budget < 1: yield ("end", {"searched": None}); return
        sent = ""; text = ""; TAG = "<search>"
        for text in self._run(ids, budget, stop_ev, "</search>" if can else None):
            show = text
            if self.search:                                                                     # never show the search call itself (or half of its tag), even with search off
                k = text.find(TAG)
                if k >= 0: show = text[:k]
                else:
                    for n in range(len(TAG) - 1, 0, -1):
                        if text.endswith(TAG[:n]): show = text[:-n]; break
            if len(show) > len(sent) and show.startswith(sent): yield ("delta", show[len(sent):]); sent = show
        import re
        m = re.search(r"<search>(.*?)(?:</search>|$)", text, re.S) if can else None
        q = re.sub(r"\s+", " ", m.group(1)).strip()[:200] if m else ""
        if self.search and not can and "<search>" in text and not stop_ev.is_set():          # he tried to search but search is off: say so instead of showing nothing
            self.gen_n = 0
            yield ("delta", ("\n" if sent and not sent.endswith("\n") else "") + "Web search is off right now, so I can't look that up. You can turn it on in the + menu (Web search) and ask again.")
            yield ("end", {"searched": None}); return
        if not q or stop_ev.is_set(): yield ("end", {"searched": None}); return
        import search as websearch
        yield ("status", "Searching the web…"); results, err = search_fn(q); yield ("status", "")
        call = text[:m.start()] + f"<search>{q}</search>"
        hist2, ids2 = self._fit(hist + [{"role": "assistant", "content": call}, {"role": "search", "content": websearch.nano_block(results, err)}], min(int(max_reply), self.ctx // 3), web)
        budget2 = min(int(max_reply), self.ctx - len(ids2) - 1)
        if sent and not sent.endswith("\n"): yield ("delta", "\n"); sent += "\n"
        out = ""
        for t2 in self._run(ids2, max(1, budget2), stop_ev):
            if len(t2) > len(out) and t2.startswith(out): yield ("delta", t2[len(out):]); out = t2
        yield ("end", {"searched": {"query": q}})
