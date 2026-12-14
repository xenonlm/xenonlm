"""Xenon-Nano serving engine: our own 154M model on CPU (PyTorch, KV cache). Same interface as engine_x3.Engine, so the app code is shared."""
import os, re, time, json, threading, torch, torch.nn.functional as F
from nano_model import Nano, Cfg, rope_tables, rot_half
from safetensors.torch import load_file
from tokenizers import Tokenizer

IM_S, IM_E, EOT = 1, 2, 0

class _Tok:
    """just enough of a transformers tokenizer for the app: tok(text, add_special_tokens=False)['input_ids']"""
    def __init__(self, t): self.t = t
    def __call__(self, text, add_special_tokens=False): return {"input_ids": self.t.encode(text).ids}

class Engine:
    def __init__(self, model_dir, threads=8):
        torch.set_num_threads(threads)
        self.t = Tokenizer.from_file(os.path.join(model_dir, "tokenizer.json")); self.tok = _Tok(self.t)
        c = Cfg(**{k: v for k, v in json.load(open(os.path.join(model_dir, "config.json"))).items() if k in Cfg.__dataclass_fields__}); self.c = c
        m = Nano(c); m.load_state_dict(load_file(os.path.join(model_dir, "model.safetensors")), strict=False); m.lm_head.weight = m.model.embed_tokens.weight
        self.m = m.float().eval(); self.cos, self.sin = rope_tables(c, "cpu"); self.lock = threading.Lock()
        print(f"nano engine ready | {m.n_params()/1e6:.0f}M params | threads {threads}", flush=True)
    # prompt: the model's own chat format, exactly as in training (no system prompt: the personality is in the weights)
    def render(self, msgs, tools=None, think=False):
        s = "".join(f"<|im_start|>{m['role']}\n{m['content'].strip()}<|im_end|>\n" for m in msgs if m["role"] in ("user", "assistant"))
        return s + "<|im_start|>assistant\n"
    def count(self, text): return len(self.t.encode(text).ids)
    @torch.no_grad()
    def _fwd(self, ids, cache, pos):
        c = self.c; hd = c.d // c.n_head; x = self.m.model.embed_tokens(torch.tensor([ids])); T = x.shape[1]
        cos, sin = self.cos[pos:pos + T], self.sin[pos:pos + T]
        for i, b in enumerate(self.m.model.layers):
            h = b.input_layernorm(x); a = b.self_attn
            q = a.q_proj(h).view(1, T, c.n_head, hd).transpose(1, 2); k = a.k_proj(h).view(1, T, c.n_kv, hd).transpose(1, 2); v = a.v_proj(h).view(1, T, c.n_kv, hd).transpose(1, 2)
            q = q * cos + rot_half(q) * sin; k = k * cos + rot_half(k) * sin
            if cache[i] is not None: k = torch.cat([cache[i][0], k], 2); v = torch.cat([cache[i][1], v], 2)
            cache[i] = (k, v); r = c.n_head // c.n_kv
            y = F.scaled_dot_product_attention(q, k.repeat_interleave(r, 1), v.repeat_interleave(r, 1), is_causal=(T > 1 and pos == 0))
            x = x + a.o_proj(y.transpose(1, 2).reshape(1, T, -1)); x = x + b.mlp(b.post_attention_layernorm(x))
        return self.m.lm_head(self.m.model.norm(x[:, -1]))[0]
    def warm(self):
        try:
            with self.lock: t0 = time.perf_counter(); list(self.respond([{"role": "user", "content": "hi"}], {}, False, "mid", None, threading.Event(), max_reply=24)); print(f"nano warm: {time.perf_counter() - t0:.1f}s", flush=True)
        except Exception as e: print("nano warm failed:", repr(e)[:120], flush=True)
    def respond(self, hist, ctx, web_on, level, search_fn, stop_ev, max_reply=160, temperature=0.3):
        ids = self.t.encode(self.render(hist)).ids; cache = [None] * self.c.n_layer; gen = []; sent = ""; t0 = time.perf_counter(); first = None; seen = 0; self.decode_n = 0; self.decode_s = 0.0; self.gen_n = 0
        lg = self._fwd(ids, cache, 0); pos = len(ids)
        for _ in range(min(max_reply, self.c.ctx - pos - 1)):
            if stop_ev.is_set(): break
            seen += 1
            for t in set(ids[-60:] + gen[-60:]): lg[t] = lg[t] - 0.6 if lg[t] > 0 else lg[t] + 0.6       # mild repeat penalty (same as in the test runs)
            p = torch.softmax(lg / 0.7, -1); v, ix = p.topk(40); nxt = int(ix[torch.multinomial(v / v.sum(), 1)])
            if nxt in (IM_E, EOT, IM_S): break
            if first is None: first = time.perf_counter()
            gen.append(nxt); text = self.t.decode(gen)
            if not text.endswith("\ufffd") and len(text) > len(sent): yield ("delta", text[len(sent):]); sent = text
            lg = self._fwd([nxt], cache, pos); pos += 1
        self.gen_n = len(gen)
        if first is not None: self.decode_n = seen - 1; self.decode_s = time.perf_counter() - first
        text = self.t.decode(gen)
        if len(text) > len(sent): yield ("delta", text[len(sent):])
        print(f"nano reply: {len(gen)} tokens in {time.perf_counter() - t0:.1f}s", flush=True)
        yield ("end", {"searched": None})
