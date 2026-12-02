"""Xenon-Nano v2: the training run on Modal (one B200 by default). Data streams in from a private Kaggle dataset while it trains.

Nov 29 (first run, the timer does this):
  modal run --detach nano2.py --seconds 5000 --total-steps 7000 --seq-len 512
Dec 1 (continue the same run; resumes from its own last.pt):
  same command, bigger --seconds / --total-steps
Jan and later (a new month, new data, starts from last month's weights):
  modal run --detach nano2.py --run-name jan --init-from v2/last.pt --ds haythamidk/<new-dataset> --n-shards <count> --total-steps <steps> --seconds <s>
  (--run-name jan keeps its checkpoints in /ckpt/jan; --init-from is read only when that folder is empty)
Finished weights for the Space: <run folder>/final-base/model.safetensors (written at the end of a run, see --final).
"""
import modal, os
GPU = os.environ.get("NANO_GPU", "B200")
TIMEOUT = int(os.environ.get("NANO_TIMEOUT", 7200))   # Modal kills the container after this many seconds
PRICES = {"B200": 0.001736, "H100": 0.001097, "H200": 0.001261}
app = modal.App("nano2-train")
image = (modal.Image.debian_slim(python_version="3.11").apt_install("build-essential").pip_install("torch", "numpy", "safetensors", "kaggle", "six")
         .add_local_file(os.path.expanduser("/data/data/com.termux/files/home/xenon/models/nano-412M-v2/code/model.py"), "/code/model.py").add_local_file(os.path.expanduser("/data/data/com.termux/files/home/xenon/models/nano-412M-v2/code/train2.py"), "/code/train2.py"))
vol = modal.Volume.from_name("nano-ckpt", create_if_missing=True)

@app.function(image=image, gpu=GPU, timeout=TIMEOUT, volumes={"/ckpt": vol}, secrets=[modal.Secret.from_name("kaggle")])
def run(seconds: float = 5000, total_steps: int = 7000, ctx: int = 512, ds: str = "haythamidk/xenon-nano-v2-mix", n_shards: int = 12, n_layer: int = 32, ffn: int = 2832, ckpt_every: int = 400, price_per_s: float = 0.0139, final: bool = False, run_name: str = "", init_from: str = ""):
    import subprocess, threading, time, os, glob, torch
    ck = f"/ckpt/{run_name}" if run_name else "/ckpt"; os.makedirs(ck, exist_ok=True)
    init = f"/ckpt/{init_from}" if init_from else ""
    if init and not os.path.exists(init): raise FileNotFoundError(f"--init-from file is not on the volume: {init}")
    if init and os.path.exists(f"{ck}/last.pt"): print("this run already has a checkpoint, resuming it; --init-from ignored", flush=True); init = ""
    n = torch.cuda.device_count(); os.makedirs("/tmp/shards", exist_ok=True); os.makedirs("/tmp/dl", exist_ok=True)
    step = int(open(f"{ck}/step.txt").read()) if os.path.exists(f"{ck}/step.txt") else 0
    start = ((step * (2 ** 20)) // ((2 ** 29 // 2048 - 1) * 2048)) % n_shards   # shard the next step reads (1M tokens per step, wraps after the last shard)
    def fetch(name):
        dst = f"/tmp/shards/{name}"
        if os.path.exists(dst): return True
        r = subprocess.run(["kaggle", "datasets", "download", "-d", ds, "-f", name, "-p", "/tmp/dl", "--force", "-q"], capture_output=True, text=True)
        z = f"/tmp/dl/{name}.zip"
        if os.path.exists(z): subprocess.run(["python3", "-c", f"import zipfile;zipfile.ZipFile('{z}').extractall('/tmp/dl')"]); os.remove(z)
        if os.path.exists(f"/tmp/dl/{name}"): os.replace(f"/tmp/dl/{name}", dst); return True
        print("download failed", name, (r.stdout + r.stderr)[-200:], flush=True); return False
    assert fetch("val.bin") and fetch("meta.txt") and fetch(f"s{start:03d}.bin"), "first data files missing"
    meta = dict(l.strip().split("=", 1) for l in open("/tmp/shards/meta.txt") if "=" in l); print("meta:", meta, flush=True)
    def bg():                                  # fetch the rest in the order training reads them; every shard stays on disk (~1 GB each) so a wrap-around finds them
        for i in range(1, n_shards):
            if not fetch(f"s{(start + i) % n_shards:03d}.bin"): break
    threading.Thread(target=bg, daemon=True).start()
    env = dict(os.environ, DEVICE="cuda", TOTAL_STEPS=str(total_steps), MAX_SECONDS=str(seconds), CKPT_DIR=ck, INIT_FROM=init, SHARD_DIR="/tmp/shards", N_SHARDS=str(n_shards), PRICE_PER_S=str(price_per_s), TORCHINDUCTOR_CACHE_DIR="/ckpt/inductor", CTX=str(ctx), N_LAYER=str(n_layer), FFN=str(ffn), CKPT_EVERY=str(ckpt_every), MICRO=str(64 * 1024 // ctx), MASK_USER="1", USER_ID=meta["user_id"], ASST_ID=meta["assistant_id"], **({"FINAL": "1"} if final else {}))
    proc = subprocess.Popen(["torchrun", "--standalone", f"--nproc_per_node={n}", "/code/train2.py"], env=env, cwd="/code")
    while proc.poll() is None:                 # commit the volume every 2 min, so a checkpoint survives even if the container is stopped
        time.sleep(120); vol.commit()
    vol.commit(); print("exit code", proc.returncode, flush=True)

@app.local_entrypoint()
def main(seconds: float = 5000, total_steps: int = 7000, seq_len: int = 512, final: bool = False, ds: str = "haythamidk/xenon-nano-v2-mix", n_shards: int = 12, run_name: str = "", init_from: str = "", ckpt_every: int = 400):
    n = int(GPU.split(":")[1]) if ":" in GPU else 1; price = PRICES.get(GPU.split(":")[0].rstrip("!"), 0.0011) * n
    if seconds > TIMEOUT - 600: raise SystemExit(f"--seconds {seconds} leaves no room in the {TIMEOUT}s timeout (needs ~600s for loading and the final save); lower --seconds or raise NANO_TIMEOUT")
    run.remote(seconds=seconds, total_steps=total_steps, ctx=seq_len, ds=ds, n_shards=n_shards, ckpt_every=ckpt_every, price_per_s=price, final=final, run_name=run_name, init_from=init_from)
