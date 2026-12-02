"""Full fine-tune of Xenon-Nano base on a chat persona (one T4). Usage: python train_chat.py <data.jsonl> <outdir> [epochs] [lr]"""
import sys, json, math, random, os, time, torch, torch.nn.functional as F
sys.path.insert(0, os.environ.get("BASE", "/kaggle/input/xenon-nano-base"))
from model import Nano, Cfg
from safetensors.torch import load_file, save_file
from tokenizers import Tokenizer
BASE = os.environ.get("BASE", "/kaggle/input/xenon-nano-base")
data_path, out = sys.argv[1], sys.argv[2]; EPOCHS = int(sys.argv[3]) if len(sys.argv) > 3 else 5; LR = float(sys.argv[4]) if len(sys.argv) > 4 else 1e-4
dev = torch.device("cuda"); tok = Tokenizer.from_file(f"{BASE}/tokenizer.json"); IM_S, IM_E = 1, 2
random.seed(0); torch.manual_seed(0)
def encode(msgs):
    ids, lab = [], []; nl = tok.encode("\n").ids
    for m in msgs:
        head = tok.encode(f"<|im_start|>{m['role']}\n").ids; body = tok.encode(m["content"].strip()).ids + [IM_E]
        ids += head + body + nl; lab += [-100] * len(head) + (body if m["role"] == "assistant" else [-100] * len(body)) + [-100] * len(nl)
    assert len(ids) == len(lab)
    return ids[:512], lab[:512]
rows = [json.loads(l) for l in open(data_path)]; random.shuffle(rows)
data = [encode(r["messages"]) for r in rows]; nval = max(40, len(data) // 20); val, train = data[:nval], data[nval:]
print(f"train {len(train)} val {len(val)} convos", flush=True)
c = Cfg(); model = Nano(c); sd = load_file(f"{BASE}/model.safetensors"); print(model.load_state_dict(sd, strict=False)); model.to(dev); model.setup_rope(dev); model.cos, model.sin = model.cos.half(), model.sin.half()
opt = torch.optim.AdamW(model.parameters(), lr=LR, betas=(0.9, 0.95), weight_decay=0.0); scaler = torch.amp.GradScaler()
BS = 16; steps = EPOCHS * math.ceil(len(train) / BS); step = 0
def batch(items):
    L = max(len(x[0]) for x in items); x = torch.full((len(items), L), 3); y = torch.full((len(items), L), -100)
    for i, (a, b) in enumerate(items): x[i, :len(a)] = torch.tensor(a); y[i, :len(b)] = torch.tensor(b)
    return x.to(dev), y.to(dev)
def loss_on(items):
    x, y = batch(items)
    with torch.autocast("cuda", dtype=torch.float16): lg = model(x)
    return F.cross_entropy(lg[:, :-1].float().reshape(-1, lg.size(-1)), y[:, 1:].reshape(-1), ignore_index=-100)
@torch.no_grad()
def vloss():
    model.eval(); t = sum(loss_on(val[i:i + BS]).item() * len(val[i:i + BS]) for i in range(0, len(val), BS)) / len(val); model.train(); return t
best, best_sd = 9e9, None; model.train(); t0 = time.time()
for ep in range(EPOCHS):
    random.shuffle(train)
    for i in range(0, len(train), BS):
        lr = LR * min(1, (step + 1) / 30) * (0.1 + 0.9 * 0.5 * (1 + math.cos(math.pi * step / steps)))
        for g in opt.param_groups: g["lr"] = lr
        loss = loss_on(train[i:i + BS]); scaler.scale(loss).backward(); scaler.unscale_(opt); torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0); scaler.step(opt); scaler.update(); opt.zero_grad(set_to_none=True); step += 1
    v = vloss(); print(f"epoch {ep+1}/{EPOCHS} train-loss {loss.item():.3f} val {v:.3f} {time.time()-t0:.0f}s", flush=True)
    if v < best: best = v; best_sd = {k: t.detach().cpu().clone() for k, t in model.state_dict().items()}
model.load_state_dict(best_sd); print("best val", best); model.eval()
os.makedirs(out, exist_ok=True)
save_file({k: v.to(torch.bfloat16).contiguous() for k, v in model.state_dict().items() if k != "lm_head.weight"}, f"{out}/model.safetensors")
json.dump(c.__dict__, open(f"{out}/config.json", "w")); open(f"{out}/tokenizer.json", "wb").write(open(f"{BASE}/tokenizer.json", "rb").read())
@torch.no_grad()
def reply(msgs, n=90):
    ids = []
    for m in msgs: ids += tok.encode(f"<|im_start|>{m[0]}\n{m[1]}").ids + [IM_E] + tok.encode("\n").ids
    ids += tok.encode("<|im_start|>assistant\n").ids; start = len(ids)
    for _ in range(n):
        x = torch.tensor([ids[-512:]], device=dev)
        with torch.autocast("cuda", dtype=torch.float16): lg = model(x)[0, -1].float()
        for t in set(ids[-60:]): lg[t] -= 0.6 if lg[t] > 0 else -0.6
        p = torch.softmax(lg / 0.7, -1); v, ix = p.topk(40); nxt = ix[torch.multinomial(v / v.sum(), 1)].item()
        if nxt == IM_E: break
        ids.append(nxt)
    return tok.decode(ids[start:])
for q in ["hi", "i'm so tired today", "who are you?", "can you write me a python script", "i like boys", "what's the capital of france", "tell me a joke", "i had a bad day", "you're annoying", "can you be my boyfriend"]:
    print("USER:", q, "\nBOT:", reply([("user", q)]), flush=True)
