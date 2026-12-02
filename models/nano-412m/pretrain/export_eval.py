"""After the December run: copy the 154M (from the HF repo) and the new 412M weights into one private Kaggle dataset (xenon-nano-eval-weights) so the eval runs on a Kaggle GPU.
Run: nohup modal run export_eval.py > ../run/export_eval.log 2>&1 &      (a few cents of Modal CPU, about 3 minutes; the weights never touch the phone)"""
import modal, os
app = modal.App("nano-export-eval")
HERE = os.path.dirname(os.path.abspath(__file__))
image = (modal.Image.debian_slim(python_version="3.11").pip_install("torch", extra_index_url="https://download.pytorch.org/whl/cpu").pip_install("safetensors", "huggingface_hub", "kaggle", "six")
         .add_local_file(os.path.join(HERE, "../../../backend/tools/eval_prompts.json"), "/code/eval_prompts.json"))
vol = modal.Volume.from_name("nano-ckpt")

@app.function(image=image, cpu=2, memory=8192, timeout=1200, volumes={"/ckpt": vol}, secrets=[modal.Secret.from_name("hf-backup"), modal.Secret.from_name("kaggle")])
def run():
    import json, os, shutil, subprocess, torch
    from huggingface_hub import snapshot_download
    from safetensors.torch import save_file
    out = "/work/ds"; os.makedirs(f"{out}/b412", exist_ok=True)
    a = snapshot_download("haythamuwu/xenon-nano", token=os.environ["HF_TOKEN"], local_dir=f"{out}/a154", allow_patterns=["config.json", "model.safetensors", "tokenizer.json"])
    fb = "/ckpt/final-base"
    if os.path.exists(f"{fb}/model.safetensors"): shutil.copy(f"{fb}/model.safetensors", f"{out}/b412/model.safetensors"); shutil.copy(f"{fb}/config.json", f"{out}/b412/config.json"); print("using final-base")
    else:
        st = torch.load("/ckpt/last.pt", map_location="cpu", weights_only=False); json.dump(st["cfg"], open(f"{out}/b412/config.json", "w")); print("final-base missing, using last.pt at step", st.get("step"))
        save_file({k: v.to(torch.bfloat16).contiguous() for k, v in st["model"].items() if k != "lm_head.weight"}, f"{out}/b412/model.safetensors")
    shutil.copy("/code/eval_prompts.json", out)
    user = json.load(open(os.path.expanduser("~/.kaggle/kaggle.json")))["username"] if os.path.exists(os.path.expanduser("~/.kaggle/kaggle.json")) else os.environ.get("KAGGLE_USERNAME")
    json.dump({"title": "xenon nano eval weights", "id": f"{user}/xenon-nano-eval-weights", "licenses": [{"name": "CC0-1.0"}]}, open(f"{out}/dataset-metadata.json", "w"))
    r = subprocess.run(["kaggle", "datasets", "create", "-p", out, "-r", "zip"], capture_output=True, text=True); print(r.stdout[-400:], r.stderr[-400:])
    if "already" in (r.stdout + r.stderr).lower() or r.returncode:
        r = subprocess.run(["kaggle", "datasets", "version", "-p", out, "-m", "dec run", "-r", "zip"], capture_output=True, text=True); print(r.stdout[-400:], r.stderr[-400:])
    print("files:", {d: os.listdir(f"{out}/{d}") for d in ("a154", "b412")})
@app.local_entrypoint()
def main(): run.remote()
