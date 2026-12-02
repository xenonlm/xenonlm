"""Compare the deployed 154M Nano with the new 412M on the same simple questions and language prompts, side by side. Greedy answers are scored automatically
where there is an obvious right answer (the "expect" words); everything is also printed in full so you can read it. Optionally uploads the 412M (CTranslate2) to the repo for deployment.
Run:  cd ~/xenon/backend/tools && nohup modal run eval_compare.py > eval_compare.log 2>&1 &      (about 10 minutes of an 8-core CPU; add --upload to also put the 412M in the repo under v2/)
Needs: the 412M weights on the Modal volume nano-ckpt (final-base/ from a run with --final, or last.pt), the Modal secret hf-backup."""
import modal, os
HERE = os.path.dirname(os.path.abspath(__file__))
app = modal.App("nano-eval")
image = (modal.Image.debian_slim(python_version="3.11")
         .pip_install("torch", extra_index_url="https://download.pytorch.org/whl/cpu")
         .pip_install("transformers>=4.45,<5", "ctranslate2>=4.5", "huggingface_hub", "safetensors", "tokenizers", "numpy", "accelerate")
         .add_local_file(os.path.join(HERE, "eval_prompts.json"), "/code/eval_prompts.json"))
vol = modal.Volume.from_name("nano-ckpt")
REPO = "haythamuwu/xenon-nano"

def llama_folder(cfg, weights_path, tok_path, dst):
    import json, shutil
    os.makedirs(dst, exist_ok=True); shutil.copy(weights_path, f"{dst}/model.safetensors"); shutil.copy(tok_path, f"{dst}/tokenizer.json")
    json.dump({"architectures": ["LlamaForCausalLM"], "model_type": "llama", "vocab_size": cfg["vocab"], "hidden_size": cfg["d"], "intermediate_size": cfg["ffn"], "num_hidden_layers": cfg["n_layer"],
               "num_attention_heads": cfg["n_head"], "num_key_value_heads": cfg["n_kv"], "max_position_embeddings": cfg["ctx"], "rope_theta": cfg["theta"], "rms_norm_eps": cfg["eps"],
               "hidden_act": "silu", "tie_word_embeddings": True, "bos_token_id": 1, "eos_token_id": 2, "pad_token_id": 3, "attention_bias": False, "mlp_bias": False, "torch_dtype": "bfloat16"}, open(f"{dst}/config.json", "w"))
    json.dump({"tokenizer_class": "PreTrainedTokenizerFast", "bos_token": "<|im_start|>", "eos_token": "<|im_end|>", "pad_token": "<|pad|>", "unk_token": "<|endoftext|>"}, open(f"{dst}/tokenizer_config.json", "w"))

@app.function(image=image, cpu=8, memory=12288, timeout=1800, volumes={"/ckpt": vol}, secrets=[modal.Secret.from_name("hf-backup")])
def run(upload: bool = False):
    import json, time
    import ctranslate2
    from huggingface_hub import HfApi, snapshot_download
    from tokenizers import Tokenizer
    token = os.environ["HF_TOKEN"]
    a = snapshot_download(REPO, token=token, local_dir="/work/a", allow_patterns=["config.json", "tokenizer.json", "ct2/*"])      # the deployed 154M (already converted)
    tok_path = f"{a}/tokenizer.json"
    fb = "/ckpt/final-base"                                                                                                        # the new 412M
    if os.path.exists(f"{fb}/model.safetensors"): w412, c412 = f"{fb}/model.safetensors", json.load(open(f"{fb}/config.json")); print("using final-base, saved by the run", flush=True)
    else:
        import torch; from safetensors.torch import save_file
        st = torch.load("/ckpt/last.pt", map_location="cpu", weights_only=False); c412 = st["cfg"]
        save_file({k: v.to(torch.bfloat16).contiguous() for k, v in st["model"].items() if k != "lm_head.weight"}, "/work/b_w.safetensors"); w412 = "/work/b_w.safetensors"; print("final-base not found: exported from last.pt, step", st["step"], flush=True); del st
    print("412M config:", c412, flush=True)
    llama_folder(c412, w412, tok_path, "/work/b_hf")
    ctranslate2.converters.TransformersConverter("/work/b_hf").convert("/work/b_ct2", quantization="float16", force=True)
    tk = Tokenizer.from_file(tok_path); strs = lambda ids: [tk.id_to_token(i) for i in ids]; ENDS = ["<|im_end|>", "<|endoftext|>", "<|im_start|>"]
    gens = {"154M": ctranslate2.Generator(f"{a}/ct2", device="cpu", compute_type="int8", intra_threads=8), "412M": ctranslate2.Generator("/work/b_ct2", device="cpu", compute_type="int8", intra_threads=8)}
    ctx = {"154M": json.load(open(f"{a}/config.json")).get("ctx", 1024), "412M": c412["ctx"]}
    def answer(name, q, greedy):
        ids = tk.encode(f"<|im_start|>user\n{q}<|im_end|>\n<|im_start|>assistant\n").ids; out = []
        kw = dict(sampling_topk=1) if greedy else dict(sampling_topk=40, sampling_temperature=0.5)
        for st in gens[name].generate_tokens(strs(ids), max_length=min(80, ctx[name] - len(ids) - 1), repetition_penalty=1.1, end_token=ENDS, **kw):
            if st.token_id in (0, 1, 2): break
            out.append(st.token_id)
        return tk.decode(out).strip().replace("\n", " ")
    P = json.load(open("/code/eval_prompts.json")); score = {n: {} for n in gens}; rows = []
    for p in P:
        r = {"cat": p["cat"], "q": p["q"]}
        for n in gens:
            g = answer(n, p["q"], True); s = answer(n, p["q"], False); r[n] = (g, s)
            if p.get("expect"): score[n].setdefault(p["cat"], []).append(any(e in g.lower() for e in p["expect"]))
        rows.append(r)
    md = ["# Nano 154M vs 412M", "", "Auto-scored on questions with an obvious right answer (greedy answer contains an expected word):", "", "| group | 154M | 412M |", "|---|---|---|"]
    for cat in ("facts", "math", "language"):
        md.append(f"| {cat} | {sum(score['154M'][cat])}/{len(score['154M'][cat])} | {sum(score['412M'][cat])}/{len(score['412M'][cat])} |")
    tot = lambda n: (sum(sum(v) for v in score[n].values()), sum(len(v) for v in score[n].values())); md.append(f"| **all** | {tot('154M')[0]}/{tot('154M')[1]} | {tot('412M')[0]}/{tot('412M')[1]} |"); md.append("")
    cur = None
    for r in rows:
        if r["cat"] != cur: cur = r["cat"]; md += [f"## {cur}", ""]
        md += [f"**{r['q']}**", f"- 154M (greedy): {r['154M'][0]}", f"- 154M (sampled, temperature 0.5): {r['154M'][1]}", f"- 412M (greedy): {r['412M'][0]}", f"- 412M (sampled, temperature 0.5): {r['412M'][1]}", ""]
    if upload:                                                                                                                      # put the 412M next to the 154M in the repo, under v2/
        api = HfApi(token=token); json.dump(c412, open("/work/b_cfg.json", "w"))
        api.upload_file(path_or_fileobj=tok_path, path_in_repo="v2/tokenizer.json", repo_id=REPO, repo_type="model")
        api.upload_file(path_or_fileobj="/work/b_cfg.json", path_in_repo="v2/config.json", repo_id=REPO, repo_type="model")
        api.upload_folder(folder_path="/work/b_ct2", path_in_repo="v2/ct2", repo_id=REPO, repo_type="model", commit_message="Nano 412M (CTranslate2 float16) for deployment"); md.append("\n(412M uploaded to the repo under v2/)")
    return "\n".join(md)

@app.local_entrypoint()
def main(upload: bool = False):
    import datetime
    text = run.remote(upload); path = os.path.expanduser(f"~/xenon/models/nano-412M-v2/run/eval-{datetime.date.today()}.md"); open(path, "w", encoding="utf-8").write(text); print(text[:1800]); print("\nfull report:", path)
