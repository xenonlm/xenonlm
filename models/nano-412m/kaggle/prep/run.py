"""Xenon-Nano v2 data prep on Kaggle CPU: FineWeb-Edu sample-10BT -> the Nano 32k tokenizer -> uint16 shards of 2^29 tokens (s000.bin, ...) + val.bin"""
import os, glob, time, random, sys
import numpy as np, pyarrow.parquet as pq
from multiprocessing import Pool
TARGET = 7.7e9
SHARD = 2 ** 29
TOKJ = glob.glob("/kaggle/input/**/tokenizer.json", recursive=True)[0]; print("tokenizer:", TOKJ, "target", TARGET, flush=True)
def init():
    global TOK
    os.environ["TOKENIZERS_PARALLELISM"] = "false"
    from tokenizers import Tokenizer; TOK = Tokenizer.from_file(TOKJ)
def enc(args):
    texts, seed = args; rng = random.Random(seed); out = []
    for ids in (e.ids for e in TOK.encode_batch(texts)):
        if rng.random() < 0.004: ids = [1] + ids + [2]
        if rng.random() < 0.002: ids = ids + [3] * rng.randint(1, 3)
        out.append(np.array(ids + [0], dtype=np.uint16))
    return np.concatenate(out)
def main():
    from huggingface_hub import hf_hub_download
    t0 = time.time(); log = lambda *a: print(f"[{time.time()-t0:6.0f}s]", *a, flush=True)
    buf = []; nbuf = 0; n_tok = 0; shard_i = 0; chunk_id = 0
    def flush():
        nonlocal buf, nbuf, shard_i
        while nbuf >= SHARD:
            a = np.concatenate(buf); open(f"/kaggle/working/s{shard_i:03d}.bin", "wb").write(a[:SHARD].tobytes()); rest = a[SHARD:]
            log("wrote shard", shard_i, SHARD); shard_i += 1; buf = [rest]; nbuf = len(rest)
    with Pool(4, initializer=init) as pool:
        for fi in range(14):
            p = hf_hub_download("HuggingFaceFW/fineweb-edu", f"sample/10BT/{fi:03d}_00000.parquet", repo_type="dataset", local_dir="/tmp/fw"); log("downloaded file", fi)
            def gen():
                nonlocal chunk_id
                for b in pq.ParquetFile(p).iter_batches(batch_size=2000, columns=["text"]):
                    yield (b.column("text").to_pylist(), 10_000 + fi * 100_000 + chunk_id); chunk_id += 1
            for arr in pool.imap(enc, gen(), chunksize=1):
                if not os.path.exists("/kaggle/working/val.bin"): open("/kaggle/working/val.bin", "wb").write(arr.tobytes()); continue
                buf.append(arr); nbuf += len(arr); n_tok += len(arr); flush()
                if n_tok >= TARGET: break
            os.remove(p)
            if n_tok >= TARGET: break
    log(f"done {n_tok/1e9:.3f}B tokens, {shard_i} full shards (+{nbuf} leftover tokens dropped)")
    open("/kaggle/working/meta.txt", "w").write(f"train_tokens={shard_i * SHARD}\nshards={shard_i}\nshard_tokens={SHARD}\n")
main()
