"""Xenon-Nano v2 mix: 75% high-quality English dialog (chat format) + 25% FineWeb-Edu, in shards of 2^29 tokens the training job streams.
Dialog (open datasets, filtered: no code/math/LaTeX, no AI-identity or refusal boilerplate, no sexual terms, English only):
SmolTalk (magpie-ultra good/excellent, everyday, systemchats, openhermes-100k), UltraChat-200k (sft+gen), SlimOrca-Dedup, OpenAssistant oasst2 (best-ranked English), Tulu-3 (wildchat / no_robots / oasst parts)."""
import os, re, glob, json, time, random
import numpy as np, pyarrow.parquet as pq
from multiprocessing import Pool
KEY = {c: n for c, n in zip("qwertyuiopasdfghjklzxcvbnm", ["wa","qes","wrd","etf","rgy","thu","yio","uop","ip","sq","adw","sef","drg","fth","gyj","hku","jil","ko","xs","zcd","xvf","cbg","vnh","bmj","nk","mn"])}
SUBS = [(r"\byou're\b", "ur", .35), (r"\byou\b", "u", .35), (r"\byour\b", "ur", .35), (r"\bare\b", "r", .12), (r"\bwant to\b", "wanna", .4), (r"\bgoing to\b", "gonna", .4), (r"\bgot to\b", "gotta", .3), (r"\bkind of\b", "kinda", .3),
        (r"\bi don't know\b", "idk", .45), (r"\bbecause\b", "bc", .3), (r"\bto be honest\b", "tbh", .4), (r"\bplease\b", "pls", .35), (r"\bright now\b", "rn", .4), (r"\bnot gonna lie\b", "ngl", .4), (r"\bthanks\b", "thx", .25), (r"\bokay\b", "ok", .3),
        (r"\bby the way\b", "btw", .4), (r"\bwhat's up\b", "wassup", .3), (r"\bpeople\b", "ppl", .2), (r"\bhaha\b", "lol", .2), (r"\bthough\b", "tho", .25), (r"\bwith\b", "w", .05), (r"\bwithout\b", "w/o", .05), (r"\bvery\b", "so", .08)]
def typo(w, rng):
    if len(w) < 4 or not w.isalpha(): return w
    i = rng.randrange(1, len(w) - 1); op = rng.random()
    if op < .3: return w[:i] + w[i + 1] + w[i] + w[i + 2:] if i + 1 < len(w) else w                      # swap neighbours
    if op < .55: return w[:i] + w[i + 1:]                                                                 # drop a letter
    if op < .75: return w[:i] + w[i] + w[i:]                                                              # double a letter
    c = w[i].lower(); n = KEY.get(c); return w[:i] + (rng.choice(n) if n else c) + w[i + 1:]               # neighbouring key
def noisy_text(t, rng):
    if len(t) > 400 or "\n" in t.strip()[:0]: return t
    if rng.random() < .6: t = t.lower()
    for pat, rep, p in SUBS:
        if rng.random() < p: t = re.sub(pat, rep, t, flags=re.I)
    if rng.random() < .5: t = re.sub(r"\b(i)'m\b", "im", re.sub(r"\b(don|can|didn|doesn|isn|won|wasn|couldn|wouldn|aren|haven|hasn)'t\b", lambda m: m.group(1) + "t", t, flags=re.I), flags=re.I); t = re.sub(r"\b(that|what|it|here|there|let)'s\b", lambda m: m.group(1) + "s", t, flags=re.I)
    words = t.split(" ")
    words = [typo(w, rng) if rng.random() < .03 else w for w in words]; t = " ".join(words)
    if rng.random() < .05: t = re.sub(r"\b(so|no|hey|hi|yes|yeah|please|pls|why|love|okay|ok)\b", lambda m: m.group(1) + m.group(1)[-1] * rng.randint(2, 4), t, count=1, flags=re.I)
    if rng.random() < .85: t = re.sub(r"[.!]+$", "", t.rstrip())
    if t.endswith("?") and rng.random() < .5: t = t[:-1]
    return t
def noisy_conv(conv, seed):
    rng = random.Random(seed); out = []; changed = False
    for r, t in conv:
        if r == "user" and rng.random() < .85:
            n = noisy_text(t, rng); changed = changed or n != t; out.append((r, n))
        else: out.append((r, t))
    return out if changed else None

NSH = 12; TEST = False
SHARD = 2 ** 29; BLK = 2048; NB = SHARD // BLK; DL_BLK = 196608; FW_BLK = NB - DL_BLK; DL_TOK = DL_BLK * BLK; FW_TOK = FW_BLK * BLK; MAXTOK = 1700
t0 = time.time(); log = lambda *a: print(f"[{time.time()-t0:6.0f}s]", *a, flush=True)
FWDIR = os.path.dirname(glob.glob("/kaggle/input/**/s000.bin", recursive=True)[0]); TOKJ = glob.glob("/kaggle/input/**/tokenizer.json", recursive=True)[0]; log("fw", FWDIR, "tok", TOKJ)
from tokenizers import Tokenizer
_ids = Tokenizer.from_file(TOKJ).encode("<|im_start|>user\nx<|im_end|>\n<|im_start|>assistant\nx<|im_end|>").ids; _second = [i for i, t in enumerate(_ids) if t == 1][1]
user_id, asst_id = _ids[1], _ids[_second + 1]; log("role token ids: user", user_id, "assistant", asst_id, "(token stream", _ids, ")"); assert user_id != asst_id
BAD = re.compile(r"```|\bdef \w+\(|\bimport \w+|#include|</?(div|span|html|body|script)|\$\$|\\frac|\\begin|\bSELECT\b.*\bFROM\b|\bas an ai\b|language model|chatgpt|openai|anthropic|\bclaude\b|\bgemini\b|\bllama\b|\bqwen\b|\bi(?:'m| am) sorry, but\b|\bi cannot (?:assist|help|provide|fulfill)\b|\bi can't (?:assist|help|provide)\b|\b(porn\w*|erotic\w*|nude|naked|sexual(?:ly)?|orgasm|penis|vagina|blowjob|nsfw|fetish|horny|rape|suicide|self-harm)\b", re.I)
def good(conv):
    if len(conv) < 2 or conv[0][0] != "user": return False
    txt = " ".join(t for _, t in conv)
    if len(txt) < 80 or BAD.search(txt): return False
    if sum(c.isascii() for c in txt) / len(txt) < 0.985 or " the " not in txt.lower(): return False
    for i, (r, t) in enumerate(conv):
        if r != ("user", "assistant")[i % 2] or not t.strip(): return False
    return True
def clean(t): return re.sub(r"\n{3,}", "\n\n", t.strip())
def conv_from_messages(m):
    conv = [(x["role"], clean(x["content"])) for x in m if x["role"] in ("user", "assistant")]
    if conv and conv[-1][0] == "user": conv = conv[:-1]
    return conv
def conv_from_sharegpt(c):
    conv = [({"human": "user", "gpt": "assistant"}[m["from"]], clean(m["value"])) for m in c if m["from"] in ("human", "gpt")]
    if conv and conv[-1][0] == "user": conv = conv[:-1]
    return conv
def init():
    global TOK
    os.environ["TOKENIZERS_PARALLELISM"] = "false"
    from tokenizers import Tokenizer; TOK = Tokenizer.from_file(TOKJ)
def enc(chunk):
    out = []
    for conv in chunk:
        parts = [TOK.encode(f"<|im_start|>{r}\n{t}<|im_end|>\n").ids for r, t in conv]; ids = []; last_ok = 0
        for i, p in enumerate(parts):
            if len(ids) + len(p) > MAXTOK: break
            ids += p
            if conv[i][0] == "assistant": last_ok = len(ids)
        if last_ok >= 30: out.append(np.array(ids[:last_ok] + [0], dtype=np.uint16))
    return out
pool = Pool(4, initializer=init); arrsA = []; arrsB = []; stats = {}; seen = set(); TIER = "A"
def add(name, convs):
    out = []
    for c in convs:
        if not c: continue
        k = hash((c[0][1][:200], c[1][1][:120]))
        if k in seen or not good(c): continue
        seen.add(k); out.append(c)
    rt = random.Random(len(stats) * 1000 + 11); frac = 0.4 if TIER == "A" else 0.1; tw = []
    for j, c in enumerate(out):
        if rt.random() < frac:
            n = noisy_conv(c, rt.randrange(1 << 30))
            if n: tw.append(n)
    out = out + tw; stats[name + "+typo-twins"] = stats.get(name + "+typo-twins", 0) + len(tw)
    dst = arrsA if TIER == "A" else arrsB
    for res in pool.imap(enc, [out[i:i + 500] for i in range(0, len(out), 500)]): dst.extend(res); stats[name] = stats.get(name, 0) + len(res)
    log(name, "kept", stats.get(name, 0), f"| tier A {len(arrsA)} convs ~{sum(len(a) for a in arrsA)/1e6:.0f}M tok | tier B {len(arrsB)} convs ~{sum(len(a) for a in arrsB)/1e6:.0f}M tok")
from huggingface_hub import hf_hub_download, HfApi
api = HfApi(); get = lambda repo, p: hf_hub_download(repo, p, repo_type="dataset", local_dir="/tmp/hf")
def files(repo, prefix): return sorted(f for f in api.list_repo_files(repo, repo_type="dataset") if f.startswith(prefix) and f.endswith(".parquet"))
lim = (lambda L: L[:1]) if TEST else (lambda L: L)
# SmolTalk
add("everyday", [conv_from_messages(m) for m in pq.read_table(get("HuggingFaceTB/smoltalk", "data/everyday-conversations/train-00000-of-00001.parquet"), columns=["messages"]).column("messages").to_pylist()])
for f in lim(files("HuggingFaceTB/smoltalk", "data/smol-magpie-ultra/train")):
    t = pq.read_table(get("HuggingFaceTB/smoltalk", f), columns=["messages", "category", "quality"]).to_pylist()
    add("magpie", [conv_from_messages(r["messages"]) for r in t if r["quality"] in ("good", "excellent") and not re.search(r"cod|math|data", str(r["category"]), re.I)])
for name, f in (("systemchats", "data/systemchats-30k/train-00000-of-00001.parquet"), ("openhermes100k", "data/openhermes-100k/train-00000-of-00001.parquet")):
    add(name, [conv_from_messages(m) for m in pq.read_table(get("HuggingFaceTB/smoltalk", f), columns=["messages"]).column("messages").to_pylist()])
# UltraChat 200k (sft + gen)
for f in lim(files("HuggingFaceH4/ultrachat_200k", "data/train_")):
    add("ultrachat", [conv_from_messages(m) for m in pq.read_table(get("HuggingFaceH4/ultrachat_200k", f), columns=["messages"]).column("messages").to_pylist()])
# SlimOrca-Dedup
for f in lim(files("Open-Orca/SlimOrca-Dedup", "data/train")):
    add("slimorca", [conv_from_sharegpt(c) for c in pq.read_table(get("Open-Orca/SlimOrca-Dedup", f), columns=["conversations"]).column("conversations").to_pylist()])
# Tulu-3: only the human-written / real-user parts
for f in lim(files("allenai/tulu-3-sft-mixture", "data/train")):
    t = pq.read_table(get("allenai/tulu-3-sft-mixture", f), columns=["messages", "source"]).to_pylist()
    add("tulu", [conv_from_messages(r["messages"]) for r in t if re.search(r"wildchat|no_robots|oasst", str(r["source"]), re.I)])
# OpenAssistant oasst2: English, best-ranked chains
fn = files("OpenAssistant/oasst2", "data/train-")[0]
ms = pq.read_table(get("OpenAssistant/oasst2", fn), columns=["message_id", "parent_id", "text", "role", "lang", "review_result", "deleted", "rank"]).to_pylist(); byid = {m["message_id"]: m for m in ms}; oa = []
for m in ms:
    if m["role"] != "assistant" or m["lang"] != "en" or m["deleted"] or not m["review_result"] or m["rank"] not in (0, None): continue
    chain = []; cur = m
    while cur is not None: chain.append(cur); cur = byid.get(cur["parent_id"])
    chain = chain[::-1]
    if all(not c["deleted"] and c["lang"] == "en" for c in chain): oa.append([("user" if c["role"] == "prompter" else "assistant", clean(c["text"])) for c in chain])
del ms, byid; add("oasst2", oa)
# Synthetic-Persona-Chat (casual chats between two people; first speaker = user)
import csv
for f in ("data/Synthetic-Persona-Chat_train.csv",):
    rows = list(csv.DictReader(open(get("google/Synthetic-Persona-Chat", f), encoding="utf-8"))); pc = []
    for r in rows[: (500 if TEST else None)]:
        lines = [l for l in r["Best Generated Conversation"].split("\n") if l.strip()]
        if any("[" in l for l in lines) or len(lines) < 4: continue
        conv = []
        for l in lines:
            m = re.match(r"User ([12]): (.*)", l)
            if not m: conv = []; break
            conv.append(("user" if m.group(1) == "1" else "assistant", m.group(2).strip()))
        if conv and conv[-1][0] == "user": conv = conv[:-1]
        if conv: pc.append(conv)
    add("persona-chat", pc)
# ---------------- tier B: more volume, slightly lower quality ----------------
TIER = "B"
# SmolTalk magpie-ultra 'average' quality
try:
    for f in lim(files("HuggingFaceTB/smoltalk", "data/smol-magpie-ultra/train")):
        t = pq.read_table(get("HuggingFaceTB/smoltalk", f), columns=["messages", "category", "quality"]).to_pylist()
        add("magpie-avg", [conv_from_messages(r["messages"]) for r in t if r["quality"] in ("average",) and not re.search(r"cod|math|data", str(r["category"]), re.I)])
except Exception as e: log('SKIPPED source magpie-avg:', repr(e)[:200])
# UltraChat full (1.4M dialogs; first user message de-duplicated against the 200k subset above)
try:
    for i in range(1 if TEST else 10):
        batch = []
        for line in open(get("openbmb/UltraChat", f"train_{i}.jsonl"), encoding="utf-8"):
            try: d = json.loads(line)["data"]
            except Exception:
                try: d = json.JSONDecoder().raw_decode(line.strip())[0]["data"]
                except Exception: continue
            if not isinstance(d, list) or not all(isinstance(x, str) for x in d): continue
            conv = [(("user", "assistant")[j % 2], clean(x)) for j, x in enumerate(d)]
            if conv and conv[-1][0] == "user": conv = conv[:-1]
            batch.append(conv)
            if TEST and len(batch) >= 3000: break
        add("ultrachat-full", batch)
except Exception as e: log('SKIPPED source ultrachat-full:', repr(e)[:200])
# OpenOrca GPT-4 completions (single-turn tasks and explanations)
try:
    pf = pq.ParquetFile(get("Open-Orca/OpenOrca", "1M-GPT4-Augmented.parquet"))
    for bi, b in enumerate(pf.iter_batches(batch_size=100000, columns=["question", "response"])):
        rows = b.to_pylist(); add("openorca", [[("user", clean(r["question"])), ("assistant", clean(r["response"]))] for r in rows])
        if TEST: break
except Exception as e: log('SKIPPED source openorca:', repr(e)[:200])
# Orca-AgentInstruct (no code/math/tool subsets)
try:
    for sub in ("creative_content", "follow_up", "open_domain_qa", "analytical_reasoning", "brain_teaser", "rag", "rc", "text_modification"):
        for f in lim(files("microsoft/orca-agentinstruct-1M-v1", f"data/{sub}-")):
            col = pq.read_table(get("microsoft/orca-agentinstruct-1M-v1", f), columns=["messages"]).column("messages").to_pylist(); cc = []
            for m in col:
                try: msgs = json.loads(m) if isinstance(m, str) else m
                except Exception: continue
                cc.append(conv_from_messages(msgs))
            add("orca-" + sub, cc)
except Exception as e: log('SKIPPED source orca-agentinstruct:', repr(e)[:200])
pool.close()
# ---------------- knowledge slice (the 25% of each shard): open-license plain text, no chat format ----------------
# Wikipedia en (CC BY-SA 3.0 / GFDL), FineMath (ODC-BY), Project Gutenberg en (public domain). FineWeb-Edu (ODC-BY) comes from the old shards.
TOK0 = Tokenizer.from_file(TOKJ)
def docs_to_tokens(texts):
    out = []
    for t in texts:
        if t and len(t) >= 200: out.append(np.array(TOK0.encode(t.strip()).ids + [0], dtype=np.uint16))
    return out
def text_files(repo, prefix, n):
    out = []
    for f in lim(files(repo, prefix))[:n]:
        tb = pq.read_table(get(repo, f)); col = next(c for c in ("text", "content") if c in tb.column_names)
        out += docs_to_tokens(tb.column(col).to_pylist()); log("knowledge", repo, f, "docs so far", len(out))
    return out
KN = {"wiki": [], "math": [], "books": []}
for key, repo, prefix, n in (("wiki", "wikimedia/wikipedia", "20231101.en/", 4), ("math", "HuggingFaceTB/finemath", "finemath-3plus/", 4), ("books", "manu/project_gutenberg", "data/en-", 4)):
    try: KN[key] = text_files(repo, prefix, n)
    except Exception as e: log('SKIPPED knowledge', key, repr(e)[:200])
    log("knowledge", key, "docs", len(KN[key]), "tokens", sum(len(a) for a in KN[key]))
for key in KN:
    if not KN[key]: raise SystemExit(f"knowledge source {key} is empty: stop before building, it would silently change the mix")
uA = sum(len(a) for a in arrsA); uB = sum(len(a) for a in arrsB); log(f"DIALOG TOTAL tier A {len(arrsA)} convs {uA/1e9:.2f}B tok | tier B {len(arrsB)} convs {uB/1e9:.2f}B tok", stats)
rng = np.random.default_rng(5); nval = 400
oA = rng.permutation(len(arrsA)); val_arrs = [arrsA[i] for i in oA[:nval]]; trA = [arrsA[i] for i in oA[nval:]]; trB = arrsB
need = NSH * DL_TOK; shareA = 0.35; log(f"dialog needed {need/1e9:.2f}B tokens: tier A {need*shareA/sum(len(a) for a in trA):.2f} epochs, tier B {need*(1-shareA)/max(1, sum(len(a) for a in trB)):.2f} epochs")
class Cur:
    def __init__(s, arr): s.arr = arr; s.order = rng.permutation(len(arr)); s.pos = 0
    def take(s, n):
        out = []; got = 0
        while got < n:
            if s.pos >= len(s.arr): s.order = rng.permutation(len(s.arr)); s.pos = 0
            a = s.arr[s.order[s.pos]]; s.pos += 1; out.append(a); got += len(a)
        return np.concatenate(out)[:n]
cA, cB = Cur(trA), Cur(trB)
cK = {k: Cur(v) for k, v in KN.items()}
# knowledge slice = FW_TOK tokens: 50% FineWeb-Edu, 20% Wikipedia, 20% FineMath, 10% Gutenberg (all whole 2048-token blocks)
nFW = int(FW_TOK * 0.5) // BLK * BLK; nWK = int(FW_TOK * 0.2) // BLK * BLK; nBK = FW_TOK - nFW - 2 * nWK
for i in range(NSH):
    fw = np.memmap(f"{FWDIR}/s{i:03d}.bin", dtype=np.uint16, mode="r")[:nFW]; nA = int(DL_TOK * shareA) // BLK * BLK
    with open(f"/kaggle/working/s{i:03d}.bin", "wb") as f:
        f.write(fw.tobytes()); f.write(cK["wiki"].take(nWK).tobytes()); f.write(cK["math"].take(nWK).tobytes()); f.write(cK["books"].take(nBK).tobytes())
        f.write(cA.take(nA).tobytes()); f.write(cB.take(DL_TOK - nA).tobytes())
    log("wrote shard", i)
fwval = np.fromfile(f"{FWDIR}/val.bin", dtype=np.uint16); dval = np.concatenate(val_arrs)
np.concatenate([fwval[:len(fwval) // 2 // BLK * BLK], dval[:len(dval) // BLK * BLK]]).tofile("/kaggle/working/val.bin")
open("/kaggle/working/meta.txt", "w").write(f"user_id={user_id}\nassistant_id={asst_id}\nshards={NSH}\nshard_tokens={SHARD}\ndialog_share=0.75\ntierA_unique={sum(len(a) for a in trA)}\ntierB_unique={sum(len(a) for a in trB)}\n"); log("done")
