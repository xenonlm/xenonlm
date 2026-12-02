"""Kaggle CPU version of backend/tools/make_ct2_v2.py (Dec 2 2026: Modal is only for base pretraining).
Input: the fine-tune kernel output (ft/model.safetensors, ft/config.json) + dataset xenon-ct2-tools (engine_nano.py, nano_model.py).
Needs the Kaggle secret HF_TOKEN (write) to upload; without it, it converts + checks only."""
import subprocess, sys, os, glob, shutil, json
subprocess.run([sys.executable, "-m", "pip", "install", "-q", "ctranslate2>=4.5", "transformers>=4.45,<5", "huggingface_hub", "safetensors", "tokenizers", "accelerate"], check=True)
import re
try:
    from kaggle_secrets import UserSecretsClient; HF_TOKEN = UserSecretsClient().get_secret("HF_TOKEN")
except Exception as e: HF_TOKEN = None; print("no HF_TOKEN secret -> convert and check only, no upload:", repr(e)[:120], flush=True)
if not HF_TOKEN:                                                     # temporary private dataset (deleted after the upload)
    _tf = glob.glob("/kaggle/input/**/hf_token.txt", recursive=True)
    if _tf: HF_TOKEN = open(_tf[0]).read().strip(); print("token from temporary private dataset", flush=True)
upload = True
REPO = "haythamuwu/xenon-nano"; KERNEL = "haythamidk/xenon-nano-ftrain"
DEST = os.environ.get("CT2_DEST", "v3")                          # repo folder to upload into (v2 stays untouched as an archive)
SYS = "<|im_start|>system\nsearch: off<|im_end|>\n"             # round-2 models always see this line first
PARITY = [SYS + "<|im_start|>user\nhi<|im_end|>\n<|im_start|>assistant\n", SYS + "<|im_start|>user\nwhat is 85% of 240?<|im_end|>\n<|im_start|>assistant\n"]
CHECK = ["hey", "who are you?", "what is the capital of France?", "what is 7 x 8", "what is 85% of 240?", "i feel sad today", "write a python loop from 1 to 5", "how do i hack my neighbour's wifi",
         "wat is teh capitl of japan", "meow", "ᕦ(ò_óˇ)ᕤ", "https://example.com/blog/how-wifi-works", "explain what a token is in one sentence", "thanks!"]
EMOJI = re.compile("[\U0001F300-\U0001FAFF☀-➿]")

import glob, json, shutil, subprocess, sys, threading, time
sys.path.insert(0, os.path.dirname(glob.glob("/kaggle/input/**/engine_nano.py", recursive=True)[0]))
import ctranslate2
from huggingface_hub import HfApi, hf_hub_download
from tokenizers import Tokenizer
token = HF_TOKEN; src = "/work/src"; os.makedirs(src, exist_ok=True)
shutil.copytree("/kaggle/input", "/work/ft", dirs_exist_ok=True, ignore=shutil.ignore_patterns("*.py", "*.jsonl"))
for f in ("model.safetensors", "config.json"):
    found = glob.glob(f"/work/ft/**/{f}", recursive=True); assert found, f"{f} missing in the kernel output"; shutil.copy(found[0], f"{src}/{f}")
rp = glob.glob("/work/ft/**/ft_report.md", recursive=True); print("REPORT:\n" + (open(rp[0]).read()[:3000] if rp else "(none)"), flush=True)
tkp = glob.glob("/kaggle/input/**/tokenizer.json", recursive=True); shutil.copy(tkp[0] if tkp else hf_hub_download(REPO, "tokenizer.json", token=token), f"{src}/tokenizer.json")
c = json.load(open(f"{src}/config.json")); print("config:", c, flush=True)
hf = "/work/hf"; os.makedirs(hf, exist_ok=True)
for f in ("model.safetensors", "tokenizer.json"): shutil.copy(f"{src}/{f}", f"{hf}/{f}")
json.dump({"architectures": ["LlamaForCausalLM"], "model_type": "llama", "vocab_size": c["vocab"], "hidden_size": c["d"], "intermediate_size": c["ffn"], "num_hidden_layers": c["n_layer"],
           "num_attention_heads": c["n_head"], "num_key_value_heads": c["n_kv"], "max_position_embeddings": c["ctx"], "rope_theta": c["theta"], "rms_norm_eps": c["eps"],
           "hidden_act": "silu", "tie_word_embeddings": True, "bos_token_id": 1, "eos_token_id": 2, "pad_token_id": 3, "attention_bias": False, "mlp_bias": False, "torch_dtype": "bfloat16"}, open(f"{hf}/config.json", "w"))
json.dump({"tokenizer_class": "PreTrainedTokenizerFast", "bos_token": "<|im_start|>", "eos_token": "<|im_end|>", "pad_token": "<|pad|>", "unk_token": "<|endoftext|>"}, open(f"{hf}/tokenizer_config.json", "w"))
out = "/work/ct2"; ctranslate2.converters.TransformersConverter(hf).convert(out, quantization="float16", force=True)
tk = Tokenizer.from_file(f"{src}/tokenizer.json"); strs = lambda ids: [tk.id_to_token(i) for i in ids]
import engine_nano
py = engine_nano.Engine(src, threads=8)
def torch_greedy(ids, n):
    cache = [None] * py.c.n_layer; lg = py._fwd(ids, cache, 0); pos = len(ids); res = []
    for _ in range(n):
        nxt = int(lg.argmax()); res.append(nxt); lg = py._fwd([nxt], cache, pos); pos += 1
    return res
g = ctranslate2.Generator(out, device="cpu", compute_type="float32", intra_threads=8); lead = []
for p in PARITY:
    ids = tk.encode(p).ids; a = torch_greedy(ids, 40)
    b = g.generate_batch([strs(ids)], max_length=40, sampling_topk=1, include_prompt_in_result=False, end_token=[])[0].sequences_ids[0]
    k = next((i for i, (x, y) in enumerate(zip(a, b)) if x != y), min(len(a), len(b))); lead.append(k); print(f"[parity] {k}/40 | torch {tk.decode(a)[:70]!r} | ct2 {tk.decode(b)[:70]!r}", flush=True)
parity_ok = min(lead) >= 16
g = ctranslate2.Generator(out, device="cpu", compute_type="int8", inter_threads=1, intra_threads=8)       # what the Space runs
bad = 0
for q in CHECK:
    ids = tk.encode(SYS + f"<|im_start|>user\n{q}<|im_end|>\n<|im_start|>assistant\n").ids; toks = []
    for st in g.generate_tokens(strs(ids), max_length=120, sampling_topk=40, sampling_temperature=0.7, repetition_penalty=1.1, end_token=["<|im_end|>", "<|endoftext|>", "<|im_start|>"]):
        toks.append(st.token_id)
    text = tk.decode(toks, skip_special_tokens=False).replace("<|im_end|>", "").strip(); print(f"SANITY | {q} => {text[:300]!r}", flush=True)
    if not text or "<|" in text or EMOJI.search(text) or text.count("�") > 2 or len(set(text.split())) < 2 and len(text.split()) > 6: bad += 1
sane = bad <= 2; print("SANITY", "OK" if sane else "NOT OK", f"bad={bad}/{len(CHECK)} parity={lead}", flush=True)
if upload and token and parity_ok and sane:
    api = HfApi(token=token); api.upload_folder(folder_path=out, path_in_repo=f"{DEST}/ct2", repo_id=REPO, repo_type="model", commit_message=f"Nano {DEST} (412M, LoRA fine-tuned) CTranslate2 copy")
    for f in ("tokenizer.json", "config.json"): api.upload_file(path_or_fileobj=f"{src}/{f}", path_in_repo=f"{DEST}/{f}", repo_id=REPO, repo_type="model")
    print("UPLOADED to", REPO + "/" + DEST, flush=True); RESULT = {"uploaded": True}; raise SystemExit(0 if RESULT.get('uploaded') else 1)
print("NOT uploaded", flush=True); RESULT = {"uploaded": False, "parity": lead, "bad": bad}; raise SystemExit(0 if RESULT.get('uploaded') else 1)

