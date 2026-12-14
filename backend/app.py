"""XenonLM Space: custom HTML frontend + Xenon Lite inference on ZeroGPU + Supabase (auth, chats, messages).
Secrets (Space settings): SUPABASE_SECRET_KEY, HF_TOKEN (to read the private model repo).
Variables: SUPABASE_URL, SUPABASE_PUBLISHABLE_KEY, MODEL_ID, GRADIO_SSR_MODE=false."""
import os
os.environ.setdefault("PYTORCH_CUDA_ALLOC_CONF", "expandable_segments:True")
import spaces                      # must come before torch
import torch
import base64, io, json, re, threading, time
from typing import Iterator
import httpx
from fastapi.responses import HTMLResponse, Response
from gradio import Server
import avatar
from transformers import AutoModelForCausalLM, AutoTokenizer, TextIteratorStreamer

SUPABASE_URL = os.environ["SUPABASE_URL"].rstrip("/")
PUBLISHABLE = os.environ["SUPABASE_PUBLISHABLE_KEY"].strip()
SECRET = os.environ["SUPABASE_SECRET_KEY"].strip().strip('"').strip("'")
MODEL_ID = os.environ.get("MODEL_ID", "/model")     # the private model repo is mounted read-only at /model
XENON_NANO = os.environ.get("XENON_FORMAT", "v3") == "nano"       # nano = our own 154M model (engine_nano), no system prompt, no tools
XENON_X3 = os.environ.get("XENON_FORMAT", "v3") in ("x3", "nano")          # x3 = tuned Qwen3-4B (+ the original model thinking first on Xenon), tools, context lines; nano shares the same code path
OFFLINE = os.environ.get("XENON_OFFLINE", "") == "1"      # set to 1 to close the models: every chat answers "not available"
CTX = int(os.environ.get('XENON_CTX', '8192'))                 # model window
MAX_REPLY = int(os.environ.get('XENON_MAX_REPLY', '512'))
SECOND_MAX_REPLY = int(os.environ.get('XENON_SECOND_MAX_REPLY', '448'))   # the 412M model (v3): 512-token window, trims old turns itself            # hard cap for one reply; always reserved before generating -> a reply is never cut by the window
RATE_PER_HOUR = 150        # replies per user per hour
MODELS = {"xenon-lite": MODEL_ID}

def _usable_cpus():
    try:                                              # container CPU limit (cgroup v2), not the host's core count
        q, p = open("/sys/fs/cgroup/cpu.max").read().split()[:2]
        if q != "max": return max(1, int(int(q) / int(p)))
    except Exception: pass
    try: return len(os.sched_getaffinity(0))
    except Exception: return os.cpu_count() or 2
import platform
print("LIBC:", platform.libc_ver(), "| python", platform.python_version(), flush=True)
def _cg(p):
    try: return open(p).read().strip()
    except Exception: return "n/a"
try: print("CPU model:", [l.split(":", 1)[1].strip() for l in open("/proc/cpuinfo") if l.startswith("model name")][:1], flush=True)
except Exception: pass
print("HARDWARE | cgroup cpu.max:", _cg("/sys/fs/cgroup/cpu.max"), "| memory.max:", _cg("/sys/fs/cgroup/memory.max"), "| affinity cpus:", len(os.sched_getaffinity(0)), "| host cores:", os.cpu_count(), flush=True)
def _use_native_llama():
    """install the CPU-tuned llama.cpp wheel (wheels/native) into /tmp and put it first on sys.path, if this host's CPU has the needed instructions. Any problem -> keep the stock wheel."""
    if os.environ.get("XENON_NATIVE", "1") != "1": return False
    try:
        fl = set([l for l in open("/proc/cpuinfo").read().split("\n") if l.startswith("flags")][0].split(":")[1].split())
        need = {"avx512f", "avx512bw", "avx512vl", "avx512_vnni", "avx512_bf16", "avx512vbmi", "avx_vnni", "amx_int8", "amx_tile"}
        if not need <= fl: print("native llama.cpp skipped: CPU lacks", sorted(need - fl), flush=True); return False
        import glob, subprocess, sys
        whl = glob.glob(os.path.join(os.path.dirname(os.path.abspath(__file__)), "wheels", "native", "*.whl"))
        if not whl: return False
        t0 = time.perf_counter(); r = subprocess.run([sys.executable, "-m", "pip", "install", "-q", "--no-deps", "--target", "/tmp/llnative", whl[0]], capture_output=True, text=True)
        if r.returncode != 0: print("native wheel install failed:", r.stderr[-200:], flush=True); return False
        sys.path.insert(0, "/tmp/llnative")
        chk = subprocess.run([sys.executable, "-c", "import sys; sys.path.insert(0, '/tmp/llnative'); import llama_cpp; print(llama_cpp.llama_print_system_info().decode()[:300])"], capture_output=True, text=True, timeout=120)
        if chk.returncode != 0: sys.path.remove("/tmp/llnative"); print("native llama.cpp failed its import check, using the stock wheel", flush=True); return False
        print(f"native llama.cpp ON ({time.perf_counter() - t0:.0f}s):", chk.stdout.strip()[-180:], flush=True); return True
    except Exception as e:
        print("native llama.cpp not used:", repr(e)[:150], flush=True); return False

CPUS = min(_usable_cpus(), 16)
torch.set_num_threads(CPUS)
llm = None
GGUF = os.path.join(MODEL_ID, "model-q8_0.gguf")
if os.path.exists(GGUF):
    try:
        import shutil; _t0 = time.perf_counter(); shutil.copyfile(GGUF, "/tmp/model-q8_0.gguf"); GGUF = "/tmp/model-q8_0.gguf"
        print(f"model file copied to local disk in {time.perf_counter() - _t0:.0f}s", flush=True)
    except Exception as e:
        print("copy to local disk failed, reading from the mount:", repr(e), flush=True)
try:                                                  # runs on the Space CPU: no ZeroGPU quota, works for every visitor
    if XENON_NANO: raise RuntimeError("nano: own engine below")
    tok = AutoTokenizer.from_pretrained(MODEL_ID)
    EOS = tok.convert_tokens_to_ids("<|im_end|>")
    PAD = tok.pad_token_id if tok.pad_token_id is not None else EOS
    if os.path.exists(GGUF):                          # fast path: llama.cpp with an 8-bit copy of the model (4x less memory traffic per token)
        try:
            NATIVE = _use_native_llama()                      # build tuned for this CPU (AVX-512 / VNNI / AMX), only when the CPU really has those features
            from llama_cpp import Llama
            LLM_THREADS = int(os.environ.get('XENON_THREADS', '16')); llm = Llama(model_path=GGUF, n_ctx=CTX, n_threads=LLM_THREADS, n_threads_batch=LLM_THREADS, n_batch=int(os.environ.get('XENON_BATCH', '512')), flash_attn=os.environ.get('XENON_FLASH', '1') == '1', use_mmap=False, verbose=False, **({'type_k': 8, 'type_v': 8} if os.environ.get('XENON_KVQ') == '1' else {}))
            model = llm
            print("FAST ENGINE llama.cpp q8_0 loaded | threads", CPUS, flush=True)
        except Exception as e:
            print("llama.cpp unavailable, using PyTorch:", repr(e), flush=True); llm = None
    if llm is None:
        model = AutoModelForCausalLM.from_pretrained(MODEL_ID, torch_dtype=torch.float32).eval()
        if os.environ.get("XENON_INT8", "0") == "1":     # 8-bit weights (per-channel): ~4x less memory traffic per token, the main limit on CPU
            try:
                from torch.ao.quantization import quantize_dynamic, per_channel_dynamic_qconfig
                model = quantize_dynamic(model, {torch.nn.Linear: per_channel_dynamic_qconfig}, dtype=torch.qint8); print("PyTorch int8 dynamic quantization ON", flush=True)
            except Exception as e:
                print("int8 quantization failed, staying fp32:", repr(e), flush=True)
        print("model loaded on CPU (PyTorch) from", MODEL_ID, "| threads", torch.get_num_threads(), "| host cores", os.cpu_count(), flush=True)
except Exception as e:                                # site still works (login, profile, history) while the model is missing
    print("MODEL NOT LOADED:", repr(e), flush=True)
    tok = model = None; EOS = PAD = None

ENGINE = None; ENGINES = {}                           # ENGINES: extra models by id; a request that names none of them uses ENGINE
if XENON_X3:                                          # plain Xenon / Xenon Lite: tuned Qwen3-4B (+ the original model for thinking, when XENON_BASE_GGUF is set)
    try:
        import shutil, engine_x3, tzplace
        if XENON_NANO:
            _ct2 = os.path.join(MODEL_ID, "ct2"); ENGINE = None
            if os.environ.get("XENON_CT2", "1") == "1" and os.path.isdir(_ct2):          # fast engine (CTranslate2, 8-bit); any problem -> the PyTorch engine below
                try:
                    import engine_ct2; ENGINE = engine_ct2.Engine(MODEL_ID, _ct2, threads=int(os.environ.get("XENON_THREADS", min(CPUS, 8))), compute=os.environ.get("XENON_CT2_TYPE", "int8"))
                except Exception as e: print("CT2 engine not used, falling back to PyTorch:", repr(e)[:200], flush=True); ENGINE = None
            if ENGINE is None:
                import engine_nano; ENGINE = engine_nano.Engine(MODEL_ID, threads=min(CPUS, 8))
            tok = ENGINE.tok; model = ENGINE
            threading.Thread(target=ENGINE.warm, daemon=True).start()
            _v2 = os.path.join(MODEL_ID, os.environ.get("XENON_SECOND_DIR", "v3")); _v2id = "xenon-nano-" + os.environ.get("XENON_SECOND_DIR", "v3")   # second model folder (v3 replaced v2 on Dec 2; v2/ kept in the repo as an archive)                      # second model (Nano v2, 412M): same engine class, own folder v2/ (tokenizer.json, config.json, ct2/); any problem -> it is simply not offered
            if ENGINE is not None and os.environ.get("XENON_V2", "1") == "1" and os.path.isdir(os.path.join(_v2, "ct2")) and hasattr(ENGINE, "ctx"):
                try:
                    import engine_ct2; ENGINES[_v2id] = engine_ct2.Engine(_v2, os.path.join(_v2, "ct2"), threads=int(os.environ.get("XENON_THREADS", min(CPUS, 8))), compute=os.environ.get("XENON_CT2_TYPE", "int8"), temp=os.environ.get("XENON_V2_TEMP", "0.3"), rep=os.environ.get("XENON_V2_REP", "1.0"), calc=os.environ.get("XENON_V2_CALC", "1") != "0")
                    threading.Thread(target=ENGINES[_v2id].warm, daemon=True).start()
                except Exception as e: print("second Nano engine not loaded:", repr(e)[:200], flush=True)
            raise StopIteration
        NATIVE = _use_native_llama()                       # the build tuned for this CPU (AVX-512 / VNNI / AMX): the stock wheel is much slower
        def _local(p):
            if not p or not os.path.exists(p): return None
            dst = "/tmp/" + os.path.basename(p); _t = time.perf_counter(); shutil.copyfile(p, dst); print(f"copied {os.path.basename(p)} in {time.perf_counter() - _t:.0f}s", flush=True); return dst
        _tuned = _local(os.path.join(MODEL_ID, os.environ.get("XENON_TUNED_GGUF", "xenon-4b-q6_k.gguf"))); _base = _local(os.environ.get("XENON_BASE_GGUF", ""))
        ENGINE = engine_x3.Engine(_tuned, _base, MODEL_ID, n_ctx=CTX, threads=CPUS); tok = ENGINE.tok; model = ENGINE
        threading.Thread(target=ENGINE.warm, daemon=True).start()
        print("x3 engine ready | tuned", bool(_tuned), "| thinking model", bool(_base), "| threads", CPUS, flush=True)
    except StopIteration: pass
    except Exception as e:
        print("x3 ENGINE NOT LOADED:", repr(e), flush=True); tok = model = None; ENGINE = None

@spaces.GPU(duration=5)
def _zerogpu_placeholder():                           # ZeroGPU Spaces need one decorated function; never called
    return 0

# ---------------------------------------------------------------- Supabase (REST, server side)
def _admin_headers():
    h = {"apikey": SECRET, "Content-Type": "application/json"}
    if SECRET.startswith("eyJ"):                       # legacy service_role JWT also needs the bearer header
        h["Authorization"] = f"Bearer {SECRET}"
    return h

http = httpx.Client(timeout=20, limits=httpx.Limits(max_keepalive_connections=20, keepalive_expiry=600))
from concurrent.futures import ThreadPoolExecutor
POOL = ThreadPoolExecutor(8)
print("secret key looks like:", (SECRET[:10] + "…") if SECRET.startswith(("sb_secret_", "eyJ")) else "UNEXPECTED FORMAT (expected sb_secret_… or a service_role JWT)", "| length", len(SECRET), flush=True)

_auth_cache = {}
_JWKS = {"t": 0.0, "keys": {}}
def _jwk(kid):
    import jwt
    if kid not in _JWKS["keys"] or time.time() - _JWKS["t"] > 3600:
        r = http.get(f"{SUPABASE_URL}/auth/v1/.well-known/jwks.json", headers={"apikey": PUBLISHABLE}); r.raise_for_status()
        _JWKS["keys"] = {k["kid"]: jwt.PyJWK(k) for k in r.json()["keys"]}; _JWKS["t"] = time.time()
    return _JWKS["keys"][kid].key
def user_from_token(access_token: str) -> str:
    k = hashlib.sha256(access_token.encode()).hexdigest(); hit = _auth_cache.get(k)
    if hit and hit[1] > time.time(): return hit[0]
    try:                                               # the login token is signed: check the signature here (no trip to the database region)
        import jwt
        hdr = jwt.get_unverified_header(access_token)
        if hdr.get("alg") in ("ES256", "RS256") and hdr.get("kid"):
            claims = jwt.decode(access_token, _jwk(hdr["kid"]), algorithms=[hdr["alg"]], audience="authenticated", leeway=30)
            uid = claims["sub"]; _auth_cache[k] = (uid, min(float(claims["exp"]), time.time() + 300))
            if len(_auth_cache) > 5000: _auth_cache.clear()
            return uid
    except Exception as e:
        print("local token check failed, asking Supabase:", repr(e)[:120], flush=True)
    r = http.get(f"{SUPABASE_URL}/auth/v1/user", headers={"apikey": PUBLISHABLE, "Authorization": f"Bearer {access_token}"})
    if r.status_code != 200:
        raise PermissionError("not signed in")
    uid = r.json()["id"]; _auth_cache[k] = (uid, time.time() + 300)
    if len(_auth_cache) > 5000: _auth_cache.clear()
    return uid

def _keep_db_warm():                                   # the database is far away: keep one connection open so a message never pays for a new handshake
    try:
        import jwt
        r = http.get(f"{SUPABASE_URL}/auth/v1/.well-known/jwks.json", headers={"apikey": PUBLISHABLE}); r.raise_for_status()
        _JWKS["keys"] = {k["kid"]: jwt.PyJWK(k) for k in r.json()["keys"]}; _JWKS["t"] = time.time()
    except Exception as e: print("jwks prefetch failed:", repr(e)[:120], flush=True)
    while True:
        try: http.get(f"{SUPABASE_URL}/rest/v1/profiles", params={"select": "id", "limit": "0"}, headers=_admin_headers())
        except Exception: pass
        time.sleep(40)
threading.Thread(target=_keep_db_warm, daemon=True).start()

def db(method: str, table: str, params=None, body=None, prefer=None):
    h = _admin_headers()
    if prefer:
        h["Prefer"] = prefer
    r = http.request(method, f"{SUPABASE_URL}/rest/v1/{table}", params=params, json=body, headers=h)
    r.raise_for_status()
    return r.json() if r.content else None

# ---------------------------------------------------------------- generation (GPU)
from transformers import StoppingCriteria, StoppingCriteriaList
class _StopWhenSet(StoppingCriteria):
    def __init__(self, ev): self.ev = ev
    def __call__(self, input_ids, scores, **kw): return torch.full((input_ids.shape[0],), self.ev.is_set(), dtype=torch.bool, device=input_ids.device)


import re as _re
_LOOP = _re.compile(r"(.{30,200}?)\1\1$", _re.S)
def _looping(s: str) -> bool:
    """True if the end of s is the same 30-200 char chunk repeated 3 times"""
    return bool(_LOOP.search(s[-700:]))

def _dedupe_loop(text: str) -> str:
    """cut a repeating tail down to a single copy"""
    for _ in range(6):
        for L in range(30, min(400, len(text) // 2) + 1):
            if text[-L:] == text[-2 * L:-L]: text = text[:-L]; break
        else: break
    return text

def _answer_part(text: str):
    """(has_think, answer_text). answer_text is what follows </think> (or the whole text when there is no thinking)"""
    if "<think>" not in text and "</think>" not in text: return False, text.strip()
    if "</think>" not in text: return True, ""
    return True, text.split("</think>", 1)[1].strip()

def _fix_tags(text: str) -> str:
    if "</think>" in text and "<think>" not in text: text = "<think>\n" + text.lstrip()       # model forgot the opening tag
    return text

LLM_LOCK = threading.Lock()
# ---- per-chat KV cache: the model's attention memory for each recent chat is kept, so a follow-up only reads the NEW text instead of the whole chat again
import collections, ctypes
KV_ON = os.environ.get("XENON_KV", "1") == "1"
KV_STORE = collections.OrderedDict()                  # (user, chat) -> (token ids, raw KV bytes, last used)
KV_TTL = 20 * 60                                      # a chat's saved memory is dropped after 20 idle minutes
def _kv_expire():
    now = time.time()
    for k in [k for k, v in KV_STORE.items() if now - v[2] > KV_TTL]: KV_STORE.pop(k, None)
def kv_forget_user(uid):
    for k in [k for k in KV_STORE if k[0] == uid]: KV_STORE.pop(k, None)
KV_MAX_BYTES = int(float(os.environ.get("XENON_KV_MB", "1500")) * 1e6); KV_MAX_ITEMS = 40
def _common(a, b):
    n = min(len(a), len(b)); i = 0
    while i < n and a[i] == b[i]: i += 1
    return i
def _kv_save(ckey):
    try:
        import llama_cpp
        n = int(llm.n_tokens)
        if n < 64: return
        ctx = llm._ctx.ctx; size = llama_cpp.llama_state_seq_get_size(ctx, 0)
        buf = (ctypes.c_uint8 * size)()
        if llama_cpp.llama_state_seq_get_data(ctx, buf, size, 0) == 0: return
        _kv_expire(); KV_STORE.pop(ckey, None); KV_STORE[ckey] = (llm.input_ids[:n].tolist(), bytes(buf), time.time())
        while len(KV_STORE) > KV_MAX_ITEMS or sum(len(v[1]) for v in KV_STORE.values()) > KV_MAX_BYTES:
            KV_STORE.popitem(last=False)
    except Exception as e:
        print("kv save failed:", repr(e)[:160], flush=True)
def _kv_prepare(ckey, input_ids):
    """make the model's memory hold as much of THIS prompt as possible. returns how many prompt tokens are already in memory"""
    try:
        import llama_cpp
        cur = _common(llm.input_ids[:int(llm.n_tokens)].tolist(), input_ids[:-1])
        _kv_expire(); ent = KV_STORE.get(ckey)
        if ent is not None:
            ep = _common(ent[0], input_ids[:-1])
            if ep > cur + 32:                         # the saved chat state matches more of this prompt than what is loaded now
                ids, raw = ent[0], ent[1]
                llm._ctx.kv_cache_clear()
                arr = (ctypes.c_uint8 * len(raw)).from_buffer_copy(raw)
                if llama_cpp.llama_state_seq_set_data(llm._ctx.ctx, arr, len(raw), 0) == 0:
                    llm._ctx.kv_cache_clear(); llm.n_tokens = 0; return 0
                llm.input_ids[:len(ids)] = ids; llm.n_tokens = len(ids)
                return ep
        return cur
    except Exception as e:
        print("kv prepare failed:", repr(e)[:160], flush=True); return 0

def _generate_llama(input_ids, temperature, top_p, max_new, stop_ev, ckey=None):
    import queue
    q = queue.Queue(); gone = threading.Event(); DONE = object()
    def work():                                       # runs in its own thread, so the lock is ALWAYS released, even if the client vanished
        try:
            with LLM_LOCK:
                n = 0; t0 = time.perf_counter(); first = None; recent = []
                reuse = _kv_prepare(ckey, input_ids) if (KV_ON and ckey is not None) else 0
                for t in llm.generate(input_ids, temp=temperature, top_p=top_p, top_k=40 if temperature > 0 else 1, repeat_penalty=1.05, reset=True):
                    if first is None: first = time.perf_counter()
                    if t == EOS or n >= max_new or stop_ev.is_set() or gone.is_set(): break
                    n += 1; q.put(("tok", t)); recent.append(t)
                    if n % 24 == 0 and n >= 96 and _looping(tok.decode(recent[-260:], skip_special_tokens=True)): break      # stuck repeating: stop instead of running to the limit
                if KV_ON and ckey is not None:
                    _kv_save(ckey)
                    print(f"kv: prompt {len(input_ids)} tok, reused {reuse}, read {len(input_ids) - reuse} new, first token after {((first or t0) - t0) * 1000:.0f} ms | saved chats {len(KV_STORE)}", flush=True)
                q.put(("end", {"tokens": n, "tps": round(n / max(1e-6, time.perf_counter() - (first or t0)), 1) if n > 1 else 0.0}))
        except Exception as ex:
            q.put(("err", repr(ex)))
        finally:
            q.put((DONE, None))
    threading.Thread(target=work, daemon=True).start()
    gen = []; sent = ""
    try:
        while True:
            kind, val = q.get()
            if kind is DONE: break
            if kind == "tok":
                gen.append(val); text = tok.decode(gen, skip_special_tokens=True)
                if len(text) > len(sent) and not text.endswith("\ufffd"): yield ("delta", text[len(sent):]); sent = text
            elif kind == "end":
                text = tok.decode(gen, skip_special_tokens=True)
                if len(text) > len(sent): yield ("delta", text[len(sent):])
                val["ids"] = gen; yield ("done", val)
            elif kind == "err": raise RuntimeError(val)
    finally:
        gone.set()                                    # consumer finished or disconnected: tell the worker to stop

def _generate_cpu(input_ids: list, temperature: float, top_p: float, max_new: int, stop_ev, ckey=None):
    if llm is not None:
        yield from _generate_llama(input_ids, temperature, top_p, max_new, stop_ev, ckey); return
    yield from _generate_torch(input_ids, temperature, top_p, max_new, stop_ev)

def _generate_torch(input_ids: list, temperature: float, top_p: float, max_new: int, stop_ev):
    ids = torch.tensor([input_ids])
    streamer = TextIteratorStreamer(tok, skip_prompt=True, skip_special_tokens=True)
    kw = dict(input_ids=ids, attention_mask=torch.ones_like(ids), max_new_tokens=max_new, streamer=streamer,
              eos_token_id=EOS, pad_token_id=PAD, repetition_penalty=1.05, stopping_criteria=StoppingCriteriaList([_StopWhenSet(stop_ev)]))
    if temperature > 0:
        kw.update(do_sample=True, temperature=temperature, top_p=top_p)
    else:
        kw.update(do_sample=False)
    out = {}
    def run():
        with torch.no_grad():
            out["seq"] = model.generate(**kw)[0].cpu()
    t0 = time.perf_counter(); first = None
    th = threading.Thread(target=run, daemon=True); th.start()
    for piece in streamer:
        if first is None:
            first = time.perf_counter()
        if piece:
            yield ("delta", piece)
    th.join()
    gen = out["seq"][len(input_ids):].tolist()
    n = sum(1 for t in gen if t not in (EOS, PAD))
    dt = max(1e-6, time.perf_counter() - (first or t0))
    yield ("done", {"tokens": n, "tps": round(n / dt, 1) if n > 1 else 0.0, "ids": gen})

# ---------------------------------------------------------------- API
app = Server(title="XenonLM")

def _build_ids(msgs):
    chat = [{"role": m["role"], "content": m["content"]} for m in msgs]
    text = tok.apply_chat_template(chat, add_generation_prompt=True, tokenize=False)
    return [int(t) for t in tok(text, add_special_tokens=False)["input_ids"]]

XENON_X2 = os.environ.get("XENON_FORMAT", "v3") == "x2"           # x2 = plain Xenon: long system prompt + " Thinking: base/high." suffix
XENON_X3 = os.environ.get("XENON_FORMAT", "v3") in ("x3", "nano")          # x3 / nano
XENON_V4 = os.environ.get("XENON_FORMAT", "v3") in ("v4", "x2", "x3", "nano")           # v4 = system line carries "Web search is on/off", tool turns allowed
import search as websearch
SEARCH_OK = XENON_V4 and websearch.ENABLED
SYSTEM_TXT = "You are Xenon, a small, friendly AI assistant. You explain things clearly in simple words."
if XENON_X2: SYSTEM_TXT = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "x2_system.txt"), encoding="utf-8").read().strip()

def _build_ids_v4(msgs, web_on, level="base"):
    """Same text layout the v4 model was trained on. Rows with a saved search are expanded into: assistant <search> call, web block, assistant answer (last 2 only)."""
    keep = {id(m) for m in [m for m in msgs if m.get("search")][-2:]}
    s = f"<|im_start|>system\n{SYSTEM_TXT}{' Web search is on.' if web_on else ' Web search is off.'}{(' Thinking: ' + level + '.') if XENON_X2 else ''}<|im_end|>\n"
    for m in msgs:
        if m["role"] == "assistant" and m.get("search") and id(m) in keep:
            se = m["search"]; s += f"<|im_start|>assistant\n<search>{se['query']}</search><|im_end|>\n<|im_start|>web\n{websearch.format_block(se.get('results') or [])}<|im_end|>\n"
        s += f"<|im_start|>{m['role']}\n{m['content']}<|im_end|>\n"
    s += "<|im_start|>assistant\n"
    return [int(t) for t in tok(s, add_special_tokens=False)["input_ids"]]

def _plain_stream(ids, temperature, top_p, max_new, stop_ev, ckey=None):
    """generate; hold back the first few characters so a '<search>…' call is never shown to the user. yields ('delta',txt) / ('search',query) / ('end',stats,text)"""
    acc = ""; mode = None; stats = None
    for kind, val in _generate_cpu(ids, temperature, top_p, max_new, stop_ev, ckey):
        if kind == "delta":
            acc += val
            if mode is None and len(acc.lstrip()) >= 8:
                mode = "search" if acc.lstrip().startswith("<search>") else "text"
                if mode == "text": yield ("delta", acc)
            elif mode == "text": yield ("delta", val)
        else: stats = val
    if mode is None and acc: yield ("delta", acc)
    m = re.match(r"\s*<search>(.*?)</search>", acc, re.S) if acc.lstrip().startswith("<search>") else None
    if m: yield ("search", m.group(1).strip(), stats, acc)
    else: yield ("end", stats, acc)

def _save_reply(uid, chat_id, text, stats, search_info, context, full, regen):
    """one call to the database: checks the chat is yours, (re)writes the reply, updates the chat"""
    t0 = time.perf_counter()
    try:
        r = http.post(f"{SUPABASE_URL}/rest/v1/rpc/save_reply", headers=_admin_headers(), json={"p_uid": uid, "p_chat": chat_id, "p_content": text, "p_tokens": stats["tokens"], "p_tps": stats["tps"],
                      "p_search": search_info, "p_context": context, "p_full": full, "p_regen": regen})
        rid = r.json() if r.status_code == 200 else None
        if rid is None: print("save_reply failed:", r.status_code, r.text[:160], flush=True)
    except Exception as e:
        rid = None; print("save_reply error:", repr(e)[:160], flush=True)
    print(f"chat timing: save {(time.perf_counter() - t0) * 1000:.0f} ms", flush=True)
    return rid

import zoneinfo, datetime
def _clean_ctx(s, n): return re.sub(r"[\r\n\t<>|`]", " ", str(s or ""))[:n].strip()
def _x3_context(now, tz, place):
    tz = _clean_ctx(tz, 40)
    try: zi = zoneinfo.ZoneInfo(tz)
    except Exception: tz = "UTC"; zi = zoneinfo.ZoneInfo("UTC")
    return {"time": _clean_ctx(now, 40) or datetime.datetime.now(zi).strftime("%a %d %b %Y, %I:%M %p"), "tz": tz, "place": _clean_ctx(place, 80) or tzplace.place(tz)}
def _temp(v) -> float:
    try: f = float(v)
    except (TypeError, ValueError, OverflowError): return -1.0
    return round(f, 2) if 0.0 <= f <= 1.5 else -1.0
def _eng(model_id): return ENGINES.get(str(model_id or "")[:40], ENGINE)
def _x3_prompt_len(msgs, web_on, thinking, now, tz, place, eng=None):
    eng = eng or ENGINE
    ctx = _x3_context(now, tz, place); level = "high" if str(thinking).lower() == "high" else "mid"
    hist = [{"role": m["role"], "content": m["content"]} for m in msgs]
    text = eng.render([{"role": "system", "content": engine_x3.sys_text(ctx, web_on, level)}] + hist, tools=[engine_x3.TOOL] if web_on else None, think=False)
    return range(eng.count(text))                                   # only its length is used

def _gen_x3(X3, uid, chat_id, msgs, web_on, thinking, now, tz, place, max_reply, eng=None, temp=0.3):
    eng = eng or ENGINE
    """generation for the x3 format: yields stream events; leaves text/stats/search_info in X3 for the shared tail of chat()"""
    ctx = _x3_context(now, tz, place); level = "high" if str(thinking).lower() == "high" else "mid"
    hist = [{"role": m["role"], "content": m["content"]} for m in msgs]
    stop_ev = threading.Event(); STOP[(uid, chat_id)] = stop_ev; found = {}
    def search_fn(q):
        res, err = websearch.web_search(uid, q) if web_on else ([], "search unavailable")
        found["results"] = res; found["query"] = q
        return [{"title": r["title"], "url": r["url"], "content": r["snippet"], "published": None} for r in res], err
    text = ""; info = {}; t0 = time.perf_counter(); first_at = None; last_at = None; active = 0.0; first_n = 0
    with eng.lock:
        for kind, val in eng.respond(hist, ctx, web_on, level, search_fn, stop_ev, max_reply=max(16, min(int(max_reply), MAX_REPLY if eng is ENGINE else SECOND_MAX_REPLY)), temperature=temp):
            if kind == "delta":
                nowp = time.perf_counter()
                if first_at is None: first_at = nowp
                elif nowp - last_at < 2.0: active += nowp - last_at           # a gap over 2 s is a wait (a web search), not the model writing
                last_at = nowp; text += val; yield json.dumps({"t": "delta", "v": val})
            elif kind == "status": yield json.dumps({"t": "status", "v": val})
            elif kind == "end": info = val
    n = len(eng.tok(text, add_special_tokens=False)["input_ids"])
    dn, ds = getattr(eng, "decode_n", 0), getattr(eng, "decode_s", 0.0)
    if dn > 0 and ds > 0: tps = round(dn / ds, 1)                                    # the engine's own decode time: right even for a nine-token reply
    else: tps = round((n - 1) / active, 1) if active > 0.02 and n > 1 else 0.0       # tokens after the first, over the time text was flowing
    X3["text"] = text; X3["stop_ev"] = stop_ev; X3["shown"] = text; X3["stats"] = {"tokens": n, "tps": tps, "ids": range(n)}
    X3["search_info"] = {"query": found.get("query") or "", "results": found.get("results") or []} if info.get("searched") else None

UUID_RE = re.compile(r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
RATE_HITS = collections.defaultdict(collections.deque)
def _sweep(d, now, age):                                  # forget people not seen for a while, so these tables do not grow forever
    for k in [k for k, q in list(d.items()) if not q or now - q[-1] > age]: d.pop(k, None)
def _rate_ok(uid):
    now = time.time()
    if len(RATE_HITS) > 2000: _sweep(RATE_HITS, now, 3600)
    q = RATE_HITS[uid]
    while q and now - q[0] > 3600: q.popleft()
    if len(q) >= RATE_PER_HOUR: return False
    q.append(now); return True

def _parse_history(raw):
    """the browser sends the chat it already has (so the server never has to read it from the far-away database)"""
    arr = json.loads(raw)
    if not isinstance(arr, list) or not arr or len(arr) > 600: raise ValueError("bad history")
    out = []; total = 0
    for m in arr:
        role, c = m.get("role"), m.get("content")
        total += len(c) if isinstance(c, str) else 0
        if total > 400000: raise ValueError("too big")
        if role not in ("user", "assistant") or not isinstance(c, str) or len(c) > 60000: raise ValueError("bad message")
        d = {"role": role, "content": c}; se = m.get("search")
        if role == "assistant" and isinstance(se, dict) and isinstance(se.get("query"), str):
            d["search"] = {"query": se["query"][:200], "results": [{k: str(r.get(k, ""))[:700] for k in ("domain", "title", "snippet", "url")} for r in (se.get("results") or [])[:10] if isinstance(r, dict)]}
        out.append(d)
    return out

MAX_ACTIVE_CHATS = 2            # replies one person may have running at once, so one account cannot fill the shared queue
_ACTIVE = collections.Counter(); _ACTIVE_LOCK = threading.Lock()
@app.api(name="chat", concurrency_limit=2, time_limit=180)
def chat(access_token: str, chat_id: str, regenerate: bool = False, temperature: float = 0.7, top_p: float = 0.9, max_reply: int = MAX_REPLY, web: bool = False, history: str = "", thinking: str = "base", now: str = "", tz: str = "", place: str = "", model_id: str = "", chat_temp: float = -1.0) -> Iterator[str]:
    """Stream Xenon's reply to the last user message of a chat. Yields JSON strings: delta / status / done / full / error."""
    uid = None
    try: uid = user_from_token(access_token)
    except Exception: pass                                  # not signed in: the real function below answers with the error
    if uid:
        with _ACTIVE_LOCK:
            busy = _ACTIVE[uid] >= MAX_ACTIVE_CHATS
            if not busy: _ACTIVE[uid] += 1
        if busy:
            yield json.dumps({"t": "error", "v": "You already have replies running. Wait for one to finish."}); return
    try:
        yield from _chat_inner(access_token, chat_id, regenerate, temperature, top_p, max_reply, web, history, thinking, now, tz, place, model_id, chat_temp)
    finally:
        if uid:
            with _ACTIVE_LOCK:
                _ACTIVE[uid] -= 1
                if _ACTIVE[uid] <= 0: del _ACTIVE[uid]

def _chat_inner(access_token: str, chat_id: str, regenerate: bool = False, temperature: float = 0.7, top_p: float = 0.9, max_reply: int = MAX_REPLY, web: bool = False, history: str = "", thinking: str = "base", now: str = "", tz: str = "", place: str = "", model_id: str = "", chat_temp: float = -1.0) -> Iterator[str]:
    """Stream Xenon's reply to the last user message of a chat. Yields JSON strings: delta / status / done / full / error."""
    try:
        T0 = time.perf_counter(); uid = user_from_token(access_token); T_auth = time.perf_counter()
        if not UUID_RE.fullmatch(str(chat_id or "")):
            yield json.dumps({"t": "error", "v": "Chat not found."}); return
        if OFFLINE:
            yield json.dumps({"t": "error", "v": "Xenon isn't available right now. Please check back soon."}); return
        if model is None:
            yield json.dumps({"t": "error", "v": "Xenon Lite isn't uploaded yet. Check back soon!"}); return
        fast = bool(history)
        if fast:
            try: msgs = _parse_history(history)
            except Exception:
                yield json.dumps({"t": "error", "v": "Couldn't read this chat. Reload the page and try again."}); return
            if not _rate_ok(uid):
                yield json.dumps({"t": "error", "v": "You've hit the hourly limit. Try again a bit later."}); return
            T_db = time.perf_counter()
            if not msgs or msgs[-1]["role"] != "user":
                yield json.dumps({"t": "error", "v": "Nothing to reply to."}); return
        else:
            since = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() - 3600))
            f_rows = POOL.submit(db, "GET", "chats", {"id": f"eq.{chat_id}", "user_id": f"eq.{uid}", "select": "id,status,model"})
            f_recent = POOL.submit(db, "GET", "messages", {"user_id": f"eq.{uid}", "role": "eq.assistant", "created_at": f"gte.{since}", "select": "id"})
            f_msgs = POOL.submit(db, "GET", "messages", {"chat_id": f"eq.{chat_id}", "user_id": f"eq.{uid}", "select": "id,role,content,search", "order": "id.asc"})
            rows, recent, msgs = f_rows.result(), f_recent.result(), f_msgs.result(); T_db = time.perf_counter()
            if not rows:
                yield json.dumps({"t": "error", "v": "Chat not found."}); return
            if len(recent) >= RATE_PER_HOUR:
                yield json.dumps({"t": "error", "v": "You've hit the hourly limit. Try again a bit later."}); return
            if regenerate and msgs and msgs[-1]["role"] == "assistant":
                db("DELETE", "messages", {"id": f"eq.{msgs[-1]['id']}", "user_id": f"eq.{uid}"}); msgs = msgs[:-1]
            if not msgs or msgs[-1]["role"] != "user":
                yield json.dumps({"t": "error", "v": "Nothing to reply to."}); return
        _cap = MAX_REPLY if not XENON_X3 or _eng(model_id) is ENGINE else SECOND_MAX_REPLY
        max_reply = max(16, min(int(max_reply), _cap)); chat_temp = _temp(chat_temp); temperature = chat_temp if chat_temp >= 0.0 else max(0.0, min(float(temperature), 1.5)); top_p = max(0.05, min(float(top_p), 1.0))
        web_on = bool(web) and SEARCH_OK
        eng = _eng(model_id) if XENON_X3 else None; ctx_win = int(getattr(eng, "ctx", CTX)) if XENON_X3 and eng is not ENGINE else CTX     # the 412M has a 512-token window
        ids = _x3_prompt_len(msgs, web_on, thinking, now, tz, place, eng) if XENON_X3 else (_build_ids_v4(msgs, web_on, "high" if str(thinking).lower() == "high" else "base") if XENON_V4 else _build_ids(msgs))
        if len(ids) + (MAX_REPLY if eng is ENGINE or eng is None else 0) > ctx_win:      # the 412M engine drops old turns to fit, so only a single over-long message locks the chat                  # not enough room for a full-length reply -> lock, never cut
            POOL.submit(db, "PATCH", "chats", {"id": f"eq.{chat_id}", "user_id": f"eq.{uid}"}, {"status": "full", "context_tokens": len(ids)})
            yield json.dumps({"t": "full"}); return
        if XENON_X3:
            X3 = {}
            yield from _gen_x3(X3, uid, chat_id, msgs, web_on, thinking, now, tz, place, max_reply, eng, chat_temp if chat_temp >= 0.0 else 0.3)
            text, stats, stop_ev, search_info, shown = X3["text"], X3["stats"], X3["stop_ev"], X3["search_info"], X3["shown"]; first_gen = []; prompt = ids
        else:
            text = ""; stats = None; stop_ev = threading.Event(); STOP[(uid, chat_id)] = stop_ev
            search_info = None; prompt = ids; first_gen = []
            for item in _plain_stream(ids, temperature, top_p, max_reply, stop_ev, (uid, chat_id)):
                if item[0] == "delta": text += item[1]; yield json.dumps({"t": "delta", "v": item[1]})
                elif item[0] == "search":
                    _, query, st, acc = item; first_gen = st["ids"] if st else []
                    yield json.dumps({"t": "status", "v": "Searching the web…"})
                    if web_on: results, err = websearch.web_search(uid, query)
                    else: results, err = [], "search unavailable"
                    search_info = {"query": query, "results": results}
                    blockt = websearch.format_block(results, err)
                    tail = [int(t) for t in tok(f"<|im_end|>\n<|im_start|>web\n{blockt}<|im_end|>\n<|im_start|>assistant\n", add_special_tokens=False)["input_ids"]]
                    prompt = ids + first_gen + tail; stats = st
                    yield json.dumps({"t": "status", "v": ""})
                    for kind, val in _generate_cpu(prompt, temperature, top_p, max_reply, stop_ev, (uid, chat_id)):
                        if kind == "delta": text += val; yield json.dumps({"t": "delta", "v": val})
                        else: stats = {"tokens": val["tokens"], "tps": val["tps"], "ids": val["ids"]}
                else: stats = item[1]
            has_think, ans = _answer_part(_fix_tags(text))
            if has_think and not ans and not stop_ev.is_set():          # it stopped after thinking without an answer: close the thought and let it answer
                close = "" if "</think>" in text else "\n</think>\n"
                if close: text += close; yield json.dumps({"t": "delta", "v": close})
                more = ""
                for kind, val in _generate_cpu(prompt + stats["ids"] + ([int(t) for t in tok(close, add_special_tokens=False)["input_ids"]] if close else []), temperature, top_p, 220, stop_ev, (uid, chat_id)):
                    if kind == "delta": more += val; text += val; yield json.dumps({"t": "delta", "v": val})
                    else: stats = {"tokens": stats["tokens"] + val["tokens"], "tps": stats["tps"], "ids": stats["ids"] + val["ids"]}
                if not more.strip():
                    lost = "Sorry, I lost my train of thought. Please try again."; text += lost; yield json.dumps({"t": "delta", "v": lost})
        STOP.pop((uid, chat_id), None)
        if stop_ev.is_set() and not text.strip():                    # stopped before the first word: nothing to keep
            yield json.dumps({"t": "stopped"}); return
        shown = text; text = _dedupe_loop(_fix_tags(text)).strip() or "…"
        extra = {}
        if search_info is not None:                                  # the Sources line can only name domains that were really in the results
            text, used = websearch.verify_sources(text, search_info["results"])
            search_info["sources"] = used or []; extra["search"] = search_info
        T_gen = time.perf_counter()
        context = len(ids) + len(first_gen) + len(stats["ids"])
        full = context + 1 + MAX_REPLY > CTX
        if fast:                                                     # show the reply as finished right away; the save (one far-away round trip) follows
            done = {"t": "done", "tokens": stats["tokens"], "tps": stats["tps"], "context": context, "full": full, **extra, **({"final": text} if text != shown.strip() else {})}
            fut = POOL.submit(_save_reply, uid, chat_id, text, stats, search_info, context, full, bool(regenerate))
            print(f"chat timing: auth {(T_auth - T0) * 1000:.0f} ms | generate {(T_gen - T_db) * 1000:.0f} ms (first token incl.)", flush=True)
            yield json.dumps(done)
            rid = fut.result()
            yield json.dumps({"t": "saved", "id": rid})
        else:
            saved = db("POST", "messages", body={"chat_id": chat_id, "user_id": uid, "role": "assistant", "content": text,
                                                  "tokens": stats["tokens"], "tok_per_sec": stats["tps"], **({"search": search_info} if search_info is not None else {})}, prefer="return=representation")
            POOL.submit(db, "PATCH", "chats", {"id": f"eq.{chat_id}", "user_id": f"eq.{uid}"}, {"context_tokens": context, "status": "full" if full else "active",
                                                                        "updated_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())})
            yield json.dumps({"t": "done", "id": saved[0]["id"], "tokens": stats["tokens"], "tps": stats["tps"], "context": context, "full": full, **extra, **({"final": text} if text != shown.strip() else {})})
    except PermissionError:
        yield json.dumps({"t": "error", "v": "Please sign in again."})
    except Exception as e:                              # never leak internals to the browser
        print("chat error:", repr(e), flush=True)
        yield json.dumps({"t": "error", "v": "Something went wrong. Try again."})

ALLOWED_ORIGINS = {"https://xenonlm.com", "https://www.xenonlm.com", "https://haythamuwu-nano.hf.space"}
CHAT_WAITING = {"n": 0}
from fastapi import Request
from fastapi.responses import StreamingResponse
@app.post("/api/chat")
async def api_chat(request: Request):
    """Same as the Gradio 'chat' call, but one streamed request (server-sent events): saves a network round trip per message. A plain text body keeps it a 'simple' request (no preflight)."""
    origin = request.headers.get("origin", ""); cors = {"Access-Control-Allow-Origin": origin, "Vary": "Origin"} if origin in ALLOWED_ORIGINS else {}
    if int(request.headers.get("content-length") or 0) > 3_000_000:
        return Response("too large", status_code=413, headers=cors)
    try:
        raw_body = await request.body()
        if len(raw_body) > 3_000_000: return Response("too large", status_code=413, headers=cors)
        b = json.loads(raw_body or b"{}")
        args = dict(access_token=str(b["access_token"]), chat_id=str(b["chat_id"]), regenerate=bool(b.get("regenerate", False)), temperature=float(b.get("temperature", 0.7)), top_p=float(b.get("top_p", 0.9)),
                    max_reply=int(b.get("max_reply", MAX_REPLY)), web=bool(b.get("web", False)), history=str(b.get("history", "")), thinking=str(b.get("thinking", "base"))[:8], now=str(b.get("now", ""))[:60], tz=str(b.get("tz", ""))[:50], place=str(b.get("place", ""))[:90], model_id=str(b.get("model", ""))[:40], chat_temp=_temp(b.get("chat_temp", -1.0)))
    except Exception:
        return Response("bad request", status_code=400, headers=cors)
    voice = bool(b.get("voice", False)) if isinstance(b, dict) else False
    if CHAT_WAITING["n"] >= 8:
        return Response("data: " + json.dumps({"t": "error", "v": "Xenon is busy right now. Try again in a moment."}) + "\n\n", media_type="text/event-stream", headers=cors)
    def gen():
        CHAT_WAITING["n"] += 1
        try:
            src = chat(**args)
            for item in (_voiced(src) if voice else src): yield f"data: {item}\n\n"
        finally: CHAT_WAITING["n"] -= 1
    return StreamingResponse(gen(), media_type="text/event-stream", headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no", **cors})

@app.api(name="check_link", concurrency_limit=8, time_limit=20)
def check_link(access_token: str, url: str) -> str:
    """'OK' if the link is safe to open, otherwise 'BLOCK'."""
    try:
        user_from_token(access_token)
        return "OK" if websearch.url_safe(str(url)[:2000]) else "BLOCK"
    except Exception:
        return "BLOCK"

@app.api(name="count_tokens", concurrency_limit=8, time_limit=30)
def count_tokens(access_token: str, chat_id: str, text: str, used: int = -1) -> str:
    """Count the tokens of an attached text file and how many tokens it may use in this chat. Returns JSON {tokens, allowed} or {error}."""
    try:
        uid = user_from_token(access_token)
        if len(text) > 400_000: return json.dumps({"error": "That file is too big."})
        used = int(used)
        if used < 0:                                           # the page didn't say: read it from the database
            used = 0
            if chat_id:
                rows = db("GET", "chats", {"id": f"eq.{chat_id}", "user_id": f"eq.{uid}", "select": "context_tokens"})
                used = int((rows[0].get("context_tokens") if rows else 0) or 0)
        n = len(tok(text, add_special_tokens=False)["input_ids"])
        allowed = max(0, CTX - MAX_REPLY - used - 200)       # 200 = system prompt, chat template and the user's own question
        return json.dumps({"tokens": n, "allowed": allowed})
    except PermissionError:
        return json.dumps({"error": "Please sign in again."})
    except Exception as e:
        print("count_tokens error:", repr(e), flush=True)
        return json.dumps({"error": "Couldn't read that file."})

STOP = {}
@app.api(name="stop", concurrency_limit=8, time_limit=15)
def stop(access_token: str, chat_id: str) -> str:
    """Ask Xenon to stop writing the current reply. The words written so far are kept."""
    try:
        ev = STOP.get((user_from_token(access_token), chat_id))
        if ev: ev.set()
        return "ok"
    except Exception:
        return "err"

@app.api(name="crop_avatar", concurrency_limit=2, time_limit=120)
def crop_avatar(access_token: str, b64: str, x: float, y: float, size: float) -> str:
    """Crop every frame of a GIF to the chosen square and shrink it to 256x256 (only what the profile picture shows is kept). Returns base64 GIF or 'ERR ...'."""
    try:
        user_from_token(access_token)
        if len(b64) > 28_000_000: return "ERR That GIF is too big (max 15 MB)."
        raw = base64.b64decode(b64)
        if len(raw) > 20 * 1024 * 1024:
            return "ERR That GIF is too big (max 15 MB)."
        return avatar.crop_gif(raw, x, y, size)          # size limits live in avatar.py
    except PermissionError:
        return "ERR Please sign in again."
    except Exception as e:
        print("avatar error:", repr(e), flush=True)
        return "ERR Couldn't read this image."

# ---------------------------------------------------------------- speech to text (faster-whisper on the CPU). Audio is decoded in memory and never stored.
STT = {"model": None, "file": None, "err": None}; STT_LOCK = threading.Lock(); STT_HITS = collections.defaultdict(collections.deque); STT_PART_HITS = collections.defaultdict(collections.deque)
def _stt_load():
    """two models: a small, quick one for dictation and Live talk (about 2.5x faster than small.en, on a 6 s clip: 0.85 s vs 2.1 s on 2 threads, same words),
    and small.en for audio files, where songs and long recordings need the better ear. Threads follow the CPUs the Space really has."""
    try:
        from faster_whisper import WhisperModel
        import numpy as np
        t0 = time.perf_counter(); th = int(os.environ.get("XENON_STT_THREADS", str(max(1, min(4, os.cpu_count() or 2)))))
        STT["model"] = WhisperModel(os.environ.get("XENON_STT_FAST", "base.en"), device="cpu", compute_type="int8", cpu_threads=th)
        list(STT["model"].transcribe(np.zeros(16000, dtype=np.float32), language="en", beam_size=1, vad_filter=False)[0])        # warm-up run
        print(f"speech-to-text (fast) ready in {time.perf_counter() - t0:.0f}s", flush=True)
        STT["file"] = WhisperModel(os.environ.get("XENON_STT", "small.en"), device="cpu", compute_type="int8", cpu_threads=th)
        list(STT["file"].transcribe(np.zeros(16000, dtype=np.float32), language="en", beam_size=1, vad_filter=False)[0])
        print(f"speech-to-text (files) ready in {time.perf_counter() - t0:.0f}s", flush=True)
    except Exception as e:
        STT["err"] = repr(e)[:200]; print("speech-to-text unavailable:", STT["err"], flush=True)
threading.Thread(target=_stt_load, daemon=True).start()
STT_MAX_SECONDS = 360
_NOTES = re.compile(r"[\u2669-\u266f\U0001F3B5\U0001F3B6\U0001F3BC\u266a\u266b]+")
def _clean_stt(t: str) -> str:
    """the speech model writes music notes / [MUSIC] / (applause) for sounds that are not words: those are not a transcript"""
    t = _NOTES.sub(" ", t); t = re.sub(r"\[[^\]]{0,40}\]|\((?:[^)]{0,40})\)", " ", t)
    t = re.sub(r"\s+", " ", t).strip()
    return t if re.search(r"[A-Za-z]{2,}", t) else ""

@app.api(name="transcribe", concurrency_limit=3, time_limit=240)
def transcribe(access_token: str, b64: str, mode: str = "dictation") -> str:
    """16 kHz mono 16-bit WAV (base64) -> JSON {"text": ...} or {"error": ...}. Nothing is saved."""
    import numpy as np, wave
    try: uid = user_from_token(access_token)
    except PermissionError: return json.dumps({"error": "Please sign in again."})
    if STT["model"] is None:
        return json.dumps({"error": "Speech to text is still starting. Try again in a minute." if STT["err"] is None else "Speech to text isn't available right now."})
    now = time.time(); part = mode == "partial"
    hits = STT_PART_HITS if part else STT_HITS
    if len(hits) > 2000: _sweep(hits, now, 3600)
    q = hits[uid]
    while q and now - q[0] > 3600: q.popleft()
    if len(q) >= (1500 if part else 300): return json.dumps({"text": ""} if part else {"error": "You've used a lot of voice this hour. Try again a bit later."})
    q.append(now)
    if part:
        # live words while you speak: at most 12 s, the fast model, and only when nobody's real turn is being read (never makes a finished turn wait)
        try:
            if len(b64) > 600_000: return json.dumps({"text": ""})
            w = wave.open(io.BytesIO(base64.b64decode(b64)))
            if w.getframerate() != 16000 or w.getnchannels() != 1 or w.getsampwidth() != 2 or w.getnframes() > 16000 * 12: return json.dumps({"text": ""})
            audio = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768.0
        except Exception: return json.dumps({"text": ""})
        if not STT_LOCK.acquire(blocking=False): return json.dumps({"text": ""})
        try:
            segs, _ = STT["model"].transcribe(audio, language="en", beam_size=1, vad_filter=False, condition_on_previous_text=False, temperature=0.0, without_timestamps=True)
            return json.dumps({"text": _clean_stt(" ".join(sg.text.strip() for sg in segs))})
        except Exception: return json.dumps({"text": ""})
        finally: STT_LOCK.release()
    try:
        if len(b64) > 22_000_000: return json.dumps({"error": "That audio is too long (max 6 minutes)."})
        raw = base64.b64decode(b64)
        w = wave.open(io.BytesIO(raw))
        if w.getframerate() != 16000 or w.getnchannels() != 1 or w.getsampwidth() != 2: return json.dumps({"error": "Couldn't read that audio."})
        n = w.getnframes()
        if n > 16000 * STT_MAX_SECONDS: return json.dumps({"error": "That audio is too long (max 6 minutes)."})
        audio = np.frombuffer(w.readframes(n), dtype=np.int16).astype(np.float32) / 32768.0
        with STT_LOCK:
            t0 = time.perf_counter()
            # dictation: skip silence (voice activity filter). audio FILES (songs, interviews, music with a singer): no filter, so sung words are not thrown away as "not speech"
            segs, _ = (STT["file"] if mode == "file" and STT["file"] is not None else STT["model"]).transcribe(audio, language="en", beam_size=1, vad_filter=(mode != "file"), condition_on_previous_text=False, temperature=0.0)
            segs = [sg for sg in segs if not (mode == "file" and sg.no_speech_prob > 0.6 and sg.avg_logprob < -0.7)]        # no-filter mode: still drop what the model itself says is probably not speech
            text = _clean_stt(" ".join(sg.text.strip() for sg in segs))
            if mode == "file" and n / 16000 > 4 and len(text.split()) < 2: text = ""                                       # a long audio that yields one stray word is music or noise
        print(f"stt: {n / 16000:.1f}s of audio in {time.perf_counter() - t0:.1f}s", flush=True)
        return json.dumps({"text": text})
    except Exception as e:
        print("stt error:", repr(e)[:200], flush=True)
        return json.dumps({"error": "Couldn't read that audio."})

# ---------------------------------------------------------------- text to speech for Live talk (Kokoro 82M, ONNX, on the CPU). Text in, short Opus clip out; nothing is saved.
# Voice: am_michael, the most natural of Kokoro's male voices. The fp32 model is used on purpose: the int8 one is 4x slower on these CPUs.
TTS = {"model": None, "err": None}; TTS_LOCK = threading.Lock(); TTS_HITS = collections.defaultdict(collections.deque)
TTS_VOICE = os.environ.get("XENON_VOICE", "am_michael")
TTS_FILES = {"kokoro-v1.0.onnx": 300_000_000, "voices-v1.0.bin": 25_000_000}           # name -> smallest believable size
def _tts_load():
    try:
        import urllib.request
        from kokoro_onnx import Kokoro
        t0 = time.perf_counter(); d = os.path.join(os.environ.get("HF_HOME", "/tmp"), "kokoro"); os.makedirs(d, exist_ok=True)
        for name, least in TTS_FILES.items():
            p = os.path.join(d, name)
            if not (os.path.exists(p) and os.path.getsize(p) >= least):
                urllib.request.urlretrieve(f"https://github.com/thewh1teagle/kokoro-onnx/releases/download/model-files-v1.0/{name}", p + ".part"); os.replace(p + ".part", p)
            if os.path.getsize(p) < least: raise RuntimeError(f"{name} looks incomplete")
        k = Kokoro(os.path.join(d, "kokoro-v1.0.onnx"), os.path.join(d, "voices-v1.0.bin")); k.create("Ready.", voice=TTS_VOICE, speed=1.0, lang="en-us")     # warm-up run
        TTS["model"] = k; print(f"text-to-speech ready in {time.perf_counter() - t0:.0f}s", flush=True)
    except Exception as e:
        TTS["err"] = repr(e)[:200]; print("text-to-speech unavailable:", TTS["err"], flush=True)
threading.Thread(target=_tts_load, daemon=True).start()
# "sentient" came out as "sentchent": the voice slides a "t" into n+sh. A tiny word break between them removes it (only inside the sen- family, so other words are untouched).
_PH_FIX = re.compile(r"(sˈɛ)n(ʃ)")
TTS_CACHE = collections.OrderedDict(); TTS_CACHE_BYTES = [0]; TTS_CACHE_MAX = 20_000_000; TTS_CACHE_LOCK = threading.Lock()     # the most recent ~20 MB of spoken sentences
_SPEAK_DROP = re.compile(r"```[\s\S]*?(```|$)|<think>[\s\S]*?(</think>|$)|https?://\S+|[*_#>`~|\[\]]|[\U0001F000-\U0001FAFF☀-➿]")
def _speakable(t: str) -> str:
    """what a person would read aloud: no code, links, markdown marks or emoji"""
    t = re.sub(r"\]\([^)\s]*\)", "]", t or ""); t = _SPEAK_DROP.sub(" ", t)
    return re.sub(r"\s+", " ", t).strip()[:500]

WARM = {"t": 0.0}
@app.api(name="warm", concurrency_limit=2, time_limit=20)
def warm(access_token: str) -> str:
    """the app calls this when you open the microphone or Live talk: one second of silence through the speech model, so its weights are in memory and the CPU is awake. At most once a minute; never waits behind a real request."""
    try: user_from_token(access_token)
    except PermissionError: return "ERR"
    now = time.time()
    if now - WARM["t"] < 60 or STT["model"] is None: return "OK"
    WARM["t"] = now
    if STT_LOCK.acquire(blocking=False):
        try:
            import numpy as np
            list(STT["model"].transcribe(np.zeros(16000, dtype=np.float32), language="en", beam_size=1, vad_filter=False)[0])
        except Exception: pass
        finally: STT_LOCK.release()
    return "OK"

def _tighten(a, sr, cap=0.18):
    """The voice leaves 0.3 to 0.45 s of silence after a full stop, which sounds like he lost his place. Every quiet stretch inside the clip
    (40 dB under its loudest 10 ms) longer than `cap` is shortened to `cap`, cut from its middle, so no sound is touched."""
    import numpy as np
    f = max(1, int(0.01 * sr)); n = len(a) // f
    if n < 3: return a
    lv = np.sqrt((a[:n * f].reshape(-1, f) ** 2).mean(1)); q = lv <= float(lv.max()) * 0.01
    keep = int(cap / 0.01); parts = []; cut = 0; i = 0
    while i < n:
        if not q[i]: i += 1; continue
        j = i
        while j < n and q[j]: j += 1
        if i > 0 and j < n and j - i > keep:                                     # inside the clip only: the edges are trimmed separately
            drop = (j - i) - keep; start = (i + j) // 2 - drop // 2
            parts.append(a[cut:start * f]); cut = (start + drop) * f
        i = j
    if not parts: return a
    parts.append(a[cut:]); return np.concatenate(parts)

def _tts_b64(t: str) -> str:
    """speakable text -> base64 Ogg/Opus (24 kHz mono), or "" when there is nothing to say. Cached by text only (never by user).
    The quiet the voice leaves at both ends of a clip is cut to a few hundredths of a second, so clips played one after another do not stop between sentences."""
    if not re.search(r"[A-Za-z0-9]", t): return ""
    key = (TTS_VOICE, t)
    with TTS_CACHE_LOCK:
        hit = TTS_CACHE.get(key)
        if hit is not None: TTS_CACHE.move_to_end(key); return hit                    # a sentence heard before ("Okay.", "Sure.") costs no CPU
    import soundfile as sf, numpy as np
    with TTS_LOCK:
        t0 = time.perf_counter()
        try: samples, sr = TTS["model"].create(_PH_FIX.sub(r"\1n \2", TTS["model"].tokenizer.phonemize(t, "en-us")), voice=TTS_VOICE, speed=1.0, lang="en-us", is_phonemes=True)
        except Exception: samples, sr = TTS["model"].create(t, voice=TTS_VOICE, speed=1.0, lang="en-us")        # the plain text path, if anything about the phonemes fails
    a = _tighten(np.asarray(samples, dtype=np.float32), sr); loud = np.where(np.abs(a) > 0.01 * (float(np.abs(a).max()) or 1.0))[0]
    if len(loud): a = a[max(0, loud[0] - int(0.04 * sr)): min(len(a), loud[-1] + int(0.09 * sr))]
    out = io.BytesIO(); sf.write(out, a, sr, format="OGG", subtype="OPUS")
    print(f"tts: {len(a) / sr:.1f}s of speech in {time.perf_counter() - t0:.2f}s", flush=True)
    res = base64.b64encode(out.getvalue()).decode()
    with TTS_CACHE_LOCK:
        TTS_CACHE[key] = res; TTS_CACHE_BYTES[0] += len(res)
        while TTS_CACHE_BYTES[0] > TTS_CACHE_MAX and TTS_CACHE: TTS_CACHE_BYTES[0] -= len(TTS_CACHE.popitem(last=False)[1])
    return res

@app.api(name="speak", concurrency_limit=2, time_limit=60)
def speak(access_token: str, text: str) -> str:
    """one sentence or two -> JSON {"audio": base64 Ogg/Opus, 24 kHz mono} or {"error": ...} (Read aloud; Live talk gets its voice inside the chat stream)"""
    try: uid = user_from_token(access_token)
    except PermissionError: return json.dumps({"error": "Please sign in again."})
    if TTS["model"] is None:
        return json.dumps({"error": "The voice is still starting. Try again in a minute." if TTS["err"] is None else "The voice isn't available right now."})
    now = time.time()
    if len(TTS_HITS) > 2000: _sweep(TTS_HITS, now, 3600)
    q = TTS_HITS[uid]
    while q and now - q[0] > 3600: q.popleft()
    if len(q) >= 600: return json.dumps({"error": "You've talked a lot this hour. Try again a bit later."})
    q.append(now)
    try: return json.dumps({"audio": _tts_b64(_speakable(text if isinstance(text, str) else ""))})
    except Exception as e:
        print("tts error:", repr(e)[:200], flush=True)
        return json.dumps({"error": "Couldn't say that."})

# ---------------------------------------------------------------- Live talk: the voice rides in the reply stream. Sentences are voiced on the server the moment the model writes them,
# so there is no second trip per sentence (phone -> server -> phone) and the first words play about one round trip sooner.
_CODE_BLOCK = re.compile(r"```[\s\S]*?(```|$)")
_ENDS = re.compile(r"[.!?…]+[\"')\]]*(\s|$)|\n\s*\n"); _CLAUSE = re.compile(r"[,;:](\s)")
def _cut(s: str, n: int, done: bool) -> int:
    """where piece number n ends in s, or 0 to wait for more text: the first at a clause (18+ characters) or sentence end, later ones gather sentences up to ~45, ~100, ~170, ~240 characters.
    Voicing a piece costs about half a second plus half its length, so each must be small enough to be ready before the one before it ends: they grow slowly."""
    ends = [m.end() for m in _ENDS.finditer(s) if m.end() < len(s) or done]
    if n == 0:
        cl = next((m.end() for m in _CLAUSE.finditer(s) if m.end() >= 18), None); c = min([x for x in (cl, ends[0] if ends else None) if x is not None], default=None)
        if c: return c
        if len(s) >= 56:
            sp = s.rfind(" ", 0, 48)
            if sp > 24: return sp + 1
    elif ends:
        cap = 45 if n == 1 else 100 if n == 2 else 170 if n == 3 else 240; best = ends[0]
        for e in ends:
            if e <= cap: best = e
            else: break
        if best > cap * 1.5:                                                     # one long sentence: break it at a clause so this piece is voiced before the last one stops playing
            cl = [m.end() for m in _CLAUSE.finditer(s) if 18 <= m.end() <= cap * 1.2]
            if cl: return cl[-1]
        return 0 if (not done and best < 24 and len(s) <= cap) else best
    if len(s) > 280:
        sp = s.rfind(" ", 0, 240); return sp + 1 if sp > 60 else 240
    return len(s) if done else 0
def _answer_now(full: str) -> str:
    if "<think>" in full and "</think>" not in full: return ""
    return _CODE_BLOCK.sub(" ", full.split("</think>", 1)[1] if "</think>" in full else full)
def _voiced(events):
    """wraps a chat stream: passes every event through and adds {"t": "audio", "text", "a"} events in order, then {"t": "audio_end"}"""
    import queue
    todo = queue.Queue(); out = queue.Queue(); END = object()
    def worker():
        while True:
            t = todo.get()
            if t is END: break
            try: a = _tts_b64(_speakable(t)) if TTS["model"] is not None else ""
            except Exception as e: print("voice error:", repr(e)[:160], flush=True); a = ""
            if a: out.put(json.dumps({"t": "audio", "text": t, "a": a}))
        out.put(END)
    threading.Thread(target=worker, daemon=True).start()
    st = {"full": "", "taken": 0, "n": 0}
    yield json.dumps({"t": "voice"})                                     # tells the app the voice comes in this stream (an older server never sends it, and the app voices the text itself)
    def feed(done):
        ans = _answer_now(st["full"])
        while st["taken"] < len(ans):
            rest = ans[st["taken"]:]; c = _cut(rest, st["n"], done)
            if c <= 0: break
            piece = rest[:c].strip(); st["taken"] += c
            if re.search(r"[A-Za-z0-9]", piece): todo.put(piece); st["n"] += 1
    try:
        for item in events:
            try: ev = json.loads(item)
            except Exception: ev = {}
            k = ev.get("t")
            if k == "delta": st["full"] += ev.get("v", ""); feed(False)
            elif k == "status" and not ev.get("v"): st["full"] = ""; st["taken"] = 0; st["n"] = 0      # the reply restarted (after a web search)
            elif k == "done" and ev.get("final"): st["full"] = ev["final"]
            yield item
            while True:
                try: x = out.get_nowait()
                except queue.Empty: break
                if x is END: break
                yield x
        feed(True)
    finally:
        todo.put(END)
    while True:
        try: x = out.get(timeout=90)
        except queue.Empty: break
        if x is END: break
        yield x
    yield json.dumps({"t": "audio_end"})

# ---------------------------------------------------------------- feedback (thumbs up / down from the app). Kept in a PRIVATE Supabase Storage bucket: no app key can read it, only this server.
# Anyone signed in can add a rating (rate-limited, size-limited, every field cut to a safe size). Reading needs the owner's feedback key: only its SHA-256 lives here,
# the page /feedback asks for the key, wrong guesses are slowed down. Entries carry a short anonymous tag, never an account id.
import hmac, secrets, hashlib, datetime, collections
FB_BUCKET = "feedback"; FB_KEY_HASH = "72cc848a397d7eb3d9b0a9f55baebfdcff288d1b94bb6c4ad28d13b78ea0f2cf"
FB_HITS = collections.defaultdict(collections.deque); FB_FAILS = collections.deque(); FB_READY = {"ok": False}
FB_NAME = re.compile(r"^\d{13}-[0-9a-f]{6}\.json$")
def _fb_ready() -> bool:
    if FB_READY["ok"]: return True
    try:
        r = http.post(f"{SUPABASE_URL}/storage/v1/bucket", json={"id": FB_BUCKET, "name": FB_BUCKET, "public": False, "file_size_limit": 600000}, headers=_admin_headers())
        if r.status_code in (200, 201, 409) or "already exists" in r.text.lower(): FB_READY["ok"] = True
        else: print("feedback bucket:", r.status_code, r.text[:160], flush=True)
    except Exception as e: print("feedback bucket error:", repr(e)[:160], flush=True)
    return FB_READY["ok"]
def _fb_clip(v, n): return v[:n] if isinstance(v, str) else ""
def _fb_own(uid: str) -> str:
    return hmac.new(SECRET.encode(), b"feedback-owner:" + uid.encode(), hashlib.sha256).hexdigest()
def _fb_remove(names) -> bool:
    try:
        r = http.request("DELETE", f"{SUPABASE_URL}/storage/v1/object/{FB_BUCKET}", headers=_admin_headers(), json={"prefixes": list(names)})
        if r.status_code == 200: return True
        print("feedback delete:", r.status_code, r.text[:160], flush=True); return False
    except Exception as e:
        print("feedback delete error:", repr(e)[:160], flush=True); return False
@app.api(name="feedback", concurrency_limit=4, time_limit=30)
def feedback(access_token: str, payload: str) -> str:
    """one rating -> 'OK' or 'ERR message'. The payload is checked field by field and rebuilt, never stored as sent."""
    try: uid = user_from_token(access_token)
    except PermissionError: return "ERR Please sign in again."
    now = time.time(); q = FB_HITS[uid]
    if len(FB_HITS) > 2000: _sweep(FB_HITS, now, 3600)
    while q and now - q[0] > 3600: q.popleft()
    if len(q) >= 30: return "ERR Too many ratings this hour."
    try:
        if not isinstance(payload, str) or len(payload) > 600_000: return "ERR Too big."
        j = json.loads(payload); rating = j.get("rating")
        if rating not in ("up", "down"): return "ERR Bad rating."
        msgs = []
        for m in (j.get("messages") or [])[:200]:
            if isinstance(m, dict) and m.get("role") in ("user", "assistant"): msgs.append({"role": m["role"], "text": _fb_clip(m.get("text"), 20000)})
        n = j.get("reply_number"); n = n if isinstance(n, int) and 0 <= n < 100000 else 0
        entry = {"time": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d %H:%M UTC"), "from": hashlib.sha256(uid.encode()).hexdigest()[:8], "rating": rating,
                 "note": _fb_clip(j.get("note"), 1000), "chat": _fb_clip(j.get("chat"), 120), "reply_number": n, "messages": msgs, "own": _fb_own(uid)}
        body = json.dumps(entry, ensure_ascii=False).encode()
        if len(body) > 500_000: return "ERR Too big."
        if not _fb_ready(): return "ERR Not ready."
        name = f"{int(now * 1000):013d}-{secrets.token_hex(3)}.json"
        r = http.post(f"{SUPABASE_URL}/storage/v1/object/{FB_BUCKET}/{name}", content=body, headers={**_admin_headers(), "Content-Type": "application/json"})
        if r.status_code not in (200, 201): print("feedback save:", r.status_code, r.text[:160], flush=True); return "ERR Couldn't save."
        q.append(now); return "OK " + name
    except Exception as e:
        print("feedback error:", repr(e)[:160], flush=True); return "ERR Couldn't save."

def _fb_owner(key) -> str | None:
    """None if the key is right, else the message to show. The right key always works (so nobody can lock the owner out by guessing);
    a wrong one costs the guesser a growing wait, and the key is 192 random bits anyway."""
    now = time.time()
    if isinstance(key, str) and len(key) <= 200 and hmac.compare_digest(hashlib.sha256(key.encode()).hexdigest(), FB_KEY_HASH): return None
    while FB_FAILS and now - FB_FAILS[0] > 600: FB_FAILS.popleft()
    FB_FAILS.append(now); time.sleep(min(3.0, 0.2 * len(FB_FAILS)))
    return "Wrong key."
@app.api(name="feedback_list", concurrency_limit=2, time_limit=60)
def feedback_list(key: str, before: str = "") -> str:
    """owner only: the newest 30 ratings older than `before` (a file name) -> JSON {"items": [...], "next": name or ""}"""
    bad = _fb_owner(key)
    if bad: return json.dumps({"error": bad})
    try:
        if not _fb_ready(): return json.dumps({"error": "The feedback store isn't ready."})
        r = http.post(f"{SUPABASE_URL}/storage/v1/object/list/{FB_BUCKET}", json={"prefix": "", "limit": 1000, "sortBy": {"column": "name", "order": "desc"}}, headers=_admin_headers())
        r.raise_for_status()
        names = [o["name"] for o in r.json() if FB_NAME.match(o.get("name", ""))]
        if before and FB_NAME.match(before): names = [n for n in names if n < before]
        page = names[:30]
        def one(n):
            g = http.get(f"{SUPABASE_URL}/storage/v1/object/{FB_BUCKET}/{n}", headers=_admin_headers())
            d = g.json() if g.status_code == 200 else {"rating": "?", "note": "(couldn't read)", "messages": []}
            d.pop("own", None); d["id"] = n; return d
        items = list(POOL.map(one, page))
        return json.dumps({"items": items, "next": page[-1] if len(names) > 30 else ""})
    except Exception as e:
        print("feedback list error:", repr(e)[:160], flush=True); return json.dumps({"error": "Couldn't read the feedback."})
@app.api(name="feedback_delete", concurrency_limit=2, time_limit=20)
def feedback_delete(key: str, name: str) -> str:
    bad = _fb_owner(key)
    if bad: return "ERR " + bad
    if not isinstance(name, str) or not FB_NAME.match(name): return "ERR Bad name."
    return "OK" if _fb_remove([name]) else "ERR Couldn't delete."

FB_TAKE_HITS = collections.defaultdict(collections.deque)
@app.api(name="feedback_retract", concurrency_limit=4, time_limit=30)
def feedback_retract(access_token: str, names: str) -> str:
    try: uid = user_from_token(access_token)
    except PermissionError: return "ERR Please sign in again."
    try: want = json.loads(names) if isinstance(names, str) and len(names) <= 4000 else None
    except ValueError: want = None
    if not isinstance(want, list) or not want or len(want) > 50 or not all(isinstance(n, str) and FB_NAME.match(n) for n in want): return "ERR Bad names."
    now = time.time(); q = FB_TAKE_HITS[uid]
    if len(FB_TAKE_HITS) > 2000: _sweep(FB_TAKE_HITS, now, 3600)
    while q and now - q[0] > 3600: q.popleft()
    if len(q) >= 60: return "ERR Too many changes this hour."
    q.append(now); own = _fb_own(uid)
    def mine(n):
        try:
            g = http.get(f"{SUPABASE_URL}/storage/v1/object/{FB_BUCKET}/{n}", headers=_admin_headers())
            if g.status_code in (400, 404): return "gone"
            return "mine" if g.status_code == 200 and hmac.compare_digest(str(g.json().get("own", "")), own) else "no"
        except Exception: return "err"
    found = list(POOL.map(mine, list(dict.fromkeys(want))))
    if "err" in found: return "ERR Try again."
    drop = [n for n, f in zip(dict.fromkeys(want), found) if f == "mine"]
    if drop and not _fb_remove(drop): return "ERR Try again."
    return "OK"

# ---------------------------------------------------------------- delete account (needs the password; removes the login, profile, chats, messages and every picture file)
DEL_HITS = collections.defaultdict(collections.deque)
@app.api(name="delete_account", concurrency_limit=2, time_limit=60)
def delete_account(access_token: str, password: str) -> str:
    """-> 'OK' or 'ERR message'."""
    try: uid = user_from_token(access_token)
    except PermissionError: return "ERR Please sign in again."
    if not isinstance(password, str) or len(password) > 200: return "ERR Wrong password."
    now = time.time()
    if len(DEL_HITS) > 2000: _sweep(DEL_HITS, now, 600)
    q = DEL_HITS[uid]
    while q and now - q[0] > 600: q.popleft()
    if len(q) >= 5: return "ERR Too many tries. Wait a few minutes."
    q.append(now)
    try:
        me = http.get(f"{SUPABASE_URL}/auth/v1/user", headers={"apikey": PUBLISHABLE, "Authorization": f"Bearer {access_token}"})
        email = me.json().get("email") if me.status_code == 200 else None
        if not email or not password: return "ERR Wrong password."
        v = http.post(f"{SUPABASE_URL}/auth/v1/token", params={"grant_type": "password"}, headers={"apikey": PUBLISHABLE}, json={"email": email, "password": password})
        if v.status_code != 200: return "ERR Wrong password."
        names = []
        lst = http.post(f"{SUPABASE_URL}/storage/v1/object/list/avatars", headers=_admin_headers(), json={"prefix": f"{uid}/", "limit": 1000})
        if lst.status_code == 200: names = [f"{uid}/{o['name']}" for o in lst.json() if o.get("name")]
        if names: http.request("DELETE", f"{SUPABASE_URL}/storage/v1/object/avatars", headers=_admin_headers(), json={"prefixes": names})
        d = http.delete(f"{SUPABASE_URL}/auth/v1/admin/users/{uid}", headers=_admin_headers())      # chats, messages and the profile go with the user (cascade)
        if d.status_code >= 300: print("delete user failed:", d.status_code, d.text[:200], flush=True); return "ERR Couldn't delete the account. Try again."
        kv_forget_user(uid)
        for k in [k for k, h in _auth_cache.items() if h[0] == uid]: _auth_cache.pop(k, None)
        return "OK"
    except Exception as e:
        print("delete account error:", repr(e)[:200], flush=True); return "ERR Couldn't delete the account. Try again."

@app.api(name="models")
def models() -> str:
    """List the available models."""
    return json.dumps([{"id": "xenon-lite", "name": "Xenon Lite", "context": CTX, "max_reply": MAX_REPLY, "search": SEARCH_OK}])

# ---------------------------------------------------------------- frontend files
import hashlib
_WEB = os.path.join(os.path.dirname(__file__), "web")
_files = sorted(os.path.join(dp, f) for dp, _, fs in os.walk(_WEB) for f in fs)
VERSION = hashlib.sha1(b"".join(open(p, "rb").read() for p in _files)).hexdigest()[:10]
def _page(name, ctype):
    data = open(os.path.join(_WEB, name), encoding="utf-8").read()
    data = data.replace("%%SUPABASE_URL%%", SUPABASE_URL).replace("%%SUPABASE_KEY%%", PUBLISHABLE).replace("%%V%%", VERSION)
    return Response(data, media_type=ctype, headers={"Cache-Control": "no-cache"})

@app.get("/", response_class=HTMLResponse)
async def index():
    return _page("index.html", "text/html")

@app.get("/app", response_class=HTMLResponse)
async def app_page():
    return _page("app.html", "text/html")

@app.get("/site.css")
async def site_css():
    return _page("site.css", "text/css")

@app.get("/landing.js")
async def landing_js():
    return _page("landing.js", "application/javascript")

@app.get("/app.js")
async def js():
    return _page("app.js", "application/javascript")

@app.get("/style.css")
async def css():
    return _page("style.css", "text/css")

_ASSETS = {"/xenon-32.png": "image/png", "/xenon-48.png": "image/png", "/xenon-180.png": "image/png", "/xenon-192.png": "image/png", "/xenon-512.png": "image/png", "/og.jpg": "image/jpeg"}
def _asset(path):
    async def handler():
        try: data = open(os.path.join(_WEB, path.lstrip("/")), "rb").read()
        except OSError: return Response(status_code=404)
        return Response(data, media_type=_ASSETS[path], headers={"Cache-Control": "public, max-age=86400"})
    return handler
for _p in _ASSETS:
    app.get(_p)(_asset(_p))

@app.get("/sw.js")
async def service_worker():
    r = _page("sw.js", "application/javascript"); r.headers["Service-Worker-Allowed"] = "/"; r.headers["Cache-Control"] = "no-cache"; return r

@app.get("/manifest.webmanifest")
async def manifest():
    return _page("manifest.webmanifest", "application/manifest+json")

@app.get("/vendor/{name}")
async def vendor(name: str):
    if name not in ("supabase.js", "gradio-client.js", "pdf.min.js", "pdf.worker.min.js"):
        return Response("Not found", status_code=404)
    return Response(open(os.path.join(_WEB, "vendor", name), "rb").read(), media_type="application/javascript", headers={"Cache-Control": "public, max-age=31536000, immutable"})

demo = app
if __name__ == "__main__":
    demo.launch(ssr_mode=False)
