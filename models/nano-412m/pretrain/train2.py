"""Xenon-Nano v2 pretraining (torchrun): resumable, warmup-stable-decay schedule, reads uint16 shards (s000.bin ...) that the launcher downloads in the background.
Env: N_LAYER D N_HEAD N_KV FFN CTX GB_SEQ MICRO LR TOTAL_STEPS MAX_SECONDS MAX_STEPS CKPT_DIR SHARD_DIR SHARD_TOK DEVICE(cuda|cpu) NOCOMPILE FINAL PRICE_PER_S"""
import os, time, math, json, contextlib, numpy as np, torch, torch.distributed as dist
from torch.nn.parallel import DistributedDataParallel as DDP
from model import Nano, Cfg
E = os.environ.get
rank, world, local = int(E("RANK", 0)), int(E("WORLD_SIZE", 1)), int(E("LOCAL_RANK", 0)); CUDA = E("DEVICE", "cuda") == "cuda"
if CUDA: torch.cuda.set_device(local); dev = torch.device("cuda", local)
else: dev = torch.device("cpu")
if world > 1: dist.init_process_group("nccl" if CUDA else "gloo", **({"device_id": dev} if CUDA else {}))
def log(*a):
    if rank == 0: print(*a, flush=True)
if CUDA: torch.backends.cuda.matmul.allow_tf32 = True
c = Cfg(vocab=32000, n_layer=int(E("N_LAYER", 28)), d=int(E("D", 1024)), n_head=int(E("N_HEAD", 16)), n_kv=int(E("N_KV", 8)), ffn=int(E("FFN", 2816)), ctx=int(E("CTX", 1024))); T = c.ctx
GB_TOK = int(E("GB_TOK", 2 ** 20)); GB = GB_TOK // T; MICRO = int(E("MICRO", 64 * 1024 // T)); ACC = GB // (world * MICRO); assert ACC * world * MICRO == GB, "GB_TOK/CTX must equal world*MICRO*ACC"
LR, MIN_FRAC, WARM, WD, DECAY_FRAC = float(E("LR", 8e-4)), 0.1, int(E("WARM", 300)), 0.1, 0.2
TOTAL = int(E("TOTAL_STEPS", 12000)); MAXS = float(E("MAX_SECONDS", 1e9)); MAXSTEP = int(E("MAX_STEPS", 0))
CK = E("CKPT_DIR", "/ckpt"); SD = E("SHARD_DIR", "/tmp/shards"); SHARD_TOK = int(E("SHARD_TOK", 2 ** 29)); BLK = int(E("BLK", 2048)); BPS = SHARD_TOK // BLK - 1; PRICE = float(E("PRICE_PER_S", 0)); NSH = int(E("N_SHARDS", 10 ** 6))
class Shards:
    def __init__(s): s.mm, s.perm = {}, {}
    def get(s, k):
        if k not in s.mm:
            p = f"{SD}/s{k:03d}.bin"; t0 = time.time()
            while not os.path.exists(p):
                time.sleep(2)
                if int(time.time() - t0) % 60 == 0: log(f"waiting for shard {k} ...")
            s.mm[k] = np.memmap(p, dtype=np.uint16, mode="r"); s.perm[k] = np.random.default_rng(1000 + k).permutation(BPS)
            for old in [o for o in s.mm if o < k - 1]: del s.mm[old], s.perm[old]
        return s.mm[k], s.perm[k]
    def seq(s, g):                       # sequence g of length T: same place in the token stream whatever T is
        tok = g * T; k, r = divmod(tok // BLK, BPS); k = k % NSH; mm, perm = s.get(k)   # wrap: after the last shard, start again (next epoch)
        in_blk = min(tok % BLK, BLK - (T + 1))   # a window never runs past its block (no fake token jump)
        off = int(perm[r]) * BLK + in_blk
        return mm[off:off + T + 1].astype(np.int64)
data = Shards()
MASK_USER = E("MASK_USER", "0") == "1"; USER_ID = int(E("USER_ID", "-1")); ASST_ID = int(E("ASST_ID", "-1"))
def split_xy(t):
    """t: (B, T+1) token ids. Returns inputs and targets; with MASK_USER the targets inside a user turn (from its <|im_start|> to its <|im_end|>) become -100,
    so the model learns only from the assistant side and the web text, and the user side is context. A window that starts in the middle of a turn counts as trained."""
    x = t[:, :-1].contiguous(); y = t[:, 1:].clone()
    if MASK_USER:
        B, L = t.shape; idx = torch.arange(L, device=t.device).expand(B, L)
        last = torch.cummax(torch.where(t == 1, idx, torch.full_like(idx, -1)), dim=1).values
        nxt = t.gather(1, (last + 1).clamp(0, L - 1)); in_user = (last >= 0) & (last + 1 < L) & (nxt == USER_ID)
        y[in_user[:, 1:]] = -100
    return x, y.contiguous()
def batch(gidx):
    x = torch.from_numpy(np.stack([data.seq(int(g)) for g in gidx])); x = x.to(dev, non_blocking=True)
    return split_xy(x)
torch.manual_seed(0); model = Nano(c).to(dev); model.setup_rope(dev); log(f"params {model.n_params()/1e6:.1f}M | world {world} micro {MICRO} acc {ACC} | seq {T} | blocks/shard {BPS} | batch {GB_TOK/1e6:.2f}M tok")
decay = [p for p in model.parameters() if p.dim() >= 2]; nod = [p for p in model.parameters() if p.dim() < 2]
opt = torch.optim.AdamW([{"params": decay, "weight_decay": WD}, {"params": nod, "weight_decay": 0.0}], lr=LR, betas=(0.9, 0.95), eps=1e-8, **({"fused": True} if CUDA else {}))
step0 = 0; ck = f"{CK}/last.pt"; INIT = E("INIT_FROM", "")
if os.path.exists(ck):                                   # same run continuing: weights + optimizer + step
    st = torch.load(ck, map_location="cpu", weights_only=False); model.load_state_dict(st["model"]); opt.load_state_dict(st["opt"]); step0 = st["step"]; del st; log(f"RESUMED from step {step0}")
elif INIT:                                               # new month: start from last month's weights, fresh optimizer and schedule
    st = torch.load(INIT, map_location="cpu", weights_only=False); model.load_state_dict(st["model"]); log(f"INIT weights from {INIT} (that run's step {st['step']}); new optimizer, schedule starts at step 0"); del st
cm = model if E("NOCOMPILE") else torch.compile(model); dm = DDP(cm, device_ids=[local]) if (world > 1 and CUDA) else (DDP(cm) if world > 1 else cm)
def lr_at(s):                                   # warmup -> flat -> linear decay over the last DECAY_FRAC of TOTAL steps
    if s < WARM: return LR * (s + 1) / WARM
    ds = int(TOTAL * (1 - DECAY_FRAC))
    return LR if s < ds else LR * (1 - (1 - MIN_FRAC) * min(1.0, (s - ds) / max(1, TOTAL - ds)))
def amp(): return torch.autocast("cuda", dtype=torch.bfloat16) if CUDA else torch.autocast("cpu", dtype=torch.bfloat16)
va = np.memmap(f"{SD}/val.bin", dtype=np.uint16, mode="r"); nva = (len(va) - 1) // T
@torch.no_grad()
def vloss(n=8):
    model.eval(); tot = 0.0
    for k in range(n):
        idx = [((k * world + rank) * MICRO + j) % nva for j in range(MICRO)]
        x = torch.from_numpy(np.stack([va[i * T:i * T + T + 1].astype(np.int64) for i in idx])).to(dev)
        xi, yi = split_xy(x)
        with amp(): tot += model(xi, yi).item()      # eager: no recompile of the compiled model
    t = torch.tensor(tot / n, device=dev)
    if world > 1: dist.all_reduce(t, op=dist.ReduceOp.AVG)
    model.train(); return t.item()
def save(step, final=False):
    if world > 1: dist.barrier()
    if rank == 0:
        os.makedirs(CK, exist_ok=True); t0 = time.time()
        torch.save({"model": model.state_dict(), "opt": opt.state_dict(), "step": step, "cfg": c.__dict__}, f"{CK}/last.tmp"); os.replace(f"{CK}/last.tmp", f"{CK}/last.pt"); open(f"{CK}/step.txt", "w").write(str(step)); log(f"checkpoint saved at step {step} ({time.time()-t0:.0f}s)")
        if final and E("FINAL"):
            from safetensors.torch import save_file
            os.makedirs(f"{CK}/final-base", exist_ok=True); save_file({k: v.detach().to(torch.bfloat16).cpu().contiguous() for k, v in model.state_dict().items() if k != "lm_head.weight"}, f"{CK}/final-base/model.safetensors"); json.dump(c.__dict__, open(f"{CK}/final-base/config.json", "w"))
    if world > 1: dist.barrier()
t0 = time.time(); tl = t0; model.train(); step = step0; lacc = torch.zeros((), device=dev); nlog = 0; stop = False; end = min(TOTAL, step0 + MAXSTEP) if MAXSTEP else TOTAL
while step < end and not stop:
    lr = lr_at(step)
    for g in opt.param_groups: g["lr"] = lr
    base = step * GB            # first sequence of this step (tokens per step are constant, so this also holds after a change of T)
    for m in range(ACC):
        x, y = batch([base + (m * world + rank) * MICRO + j for j in range(MICRO)])
        ctx = dm.no_sync() if (world > 1 and m < ACC - 1) else contextlib.nullcontext()
        with ctx:
            with amp(): loss = dm(x, y) / ACC
            loss.backward()
        lacc += loss.detach()
    gn = torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0); opt.step(); opt.zero_grad(set_to_none=True); step += 1; nlog += 1
    if step % 20 == 0 or step == end:
        if CUDA: torch.cuda.synchronize()
        now = time.time(); tps = nlog * GB * T / (now - tl); tl = now; el = now - t0
        log(f"step {step}/{TOTAL} loss {lacc.item()/nlog:.4f} gn {gn:.2f} lr {lr:.2e} {tps/1e3:.0f}k tok/s | {step*GB*T/1e9:.2f}B tok total | {el/60:.1f} min | spent ~${el*PRICE:.2f}"); lacc.zero_(); nlog = 0
        flag = torch.tensor(1.0 if el > MAXS else 0.0, device=dev)
        if world > 1: dist.all_reduce(flag, op=dist.ReduceOp.MAX)
        stop = bool(flag.item())
    if step % 500 == 0: log(f"  val loss {vloss():.4f}")
    if step % int(E("CKPT_EVERY", 1500)) == 0 and step < end and not stop: save(step)
log(f"stopping at step {step}: {'time limit' if stop else 'end of run'} | val loss {vloss():.4f}")
save(step, final=(step >= TOTAL or stop))   # also export the finished weights when a run ends on its time limit
if world > 1: dist.destroy_process_group()
