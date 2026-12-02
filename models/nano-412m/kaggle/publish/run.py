import re
import os, glob, shutil, time
import kagglehub
files = sorted(glob.glob("/kaggle/input/**/s[0-9][0-9][0-9].bin", recursive=True)) + glob.glob("/kaggle/input/**/val.bin", recursive=True) + glob.glob("/kaggle/input/**/meta.txt", recursive=True)
print(len(files), "files:", [os.path.basename(f) for f in files], flush=True)
assert any(f.endswith("s000.bin") for f in files) and any(f.endswith("val.bin") for f in files)
os.makedirs("/tmp/ds", exist_ok=True)
import numpy as np, json, shutil
from tokenizers import Tokenizer
TOKJ = glob.glob("/kaggle/input/**/tokenizer.json", recursive=True)[0]; tok = Tokenizer.from_file(TOKJ)
mine = []
for mf in sorted(glob.glob("/kaggle/input/**/mine_*.jsonl", recursive=True)):
    for l in open(mf, encoding="utf-8"):
        r = json.loads(l); ids = []
        for m in r["messages"]: ids += tok.encode(f"<|im_start|>{m['role']}\n{m['content']}<|im_end|>\n").ids
        mine.append(np.array(ids + [0], dtype=np.uint16))
print("own chats:", len(mine), "windows,", sum(len(a) for a in mine), "tokens", flush=True)
PATCH = {3: 11, 8: 12}                                   # shard -> shuffle seed: one copy of the own chats in shard 3 and another in shard 8 (overwrites the very end, which is tier B dialog)
for f in files:
    d = "/tmp/ds/" + os.path.basename(f); name = os.path.basename(f)
    m = re.fullmatch(r"s(\d{3})\.bin", name)
    if m and int(m.group(1)) in PATCH and mine:
        rng = np.random.default_rng(PATCH[int(m.group(1))]); order = rng.permutation(len(mine)); arr = np.concatenate([mine[i] for i in order]); arr = np.concatenate([arr, np.zeros((-len(arr)) % 2048, dtype=np.uint16)])
        shutil.copyfile(f, d)
        with open(d, "r+b") as fo: fo.seek(os.path.getsize(d) - arr.nbytes); fo.write(arr.tobytes())
        print("patched", name, "with", len(arr), "tokens", flush=True)
    elif not os.path.exists(d): os.symlink(f, d)
t0 = time.time(); r = kagglehub.dataset_upload("haythamidk/xenon-nano-v2-mix", "/tmp/ds", version_notes="FineWeb-Edu plus dialog mix shards for xenon nano v2"); print("UPLOAD OK", r, f"{time.time()-t0:.0f}s", flush=True)
