"""Xenon-Nano model: Llama-compatible layout (HF key names), GQA, RoPE, RMSNorm, SwiGLU, tied embeddings. ~154M params."""
import math, torch, torch.nn as nn, torch.nn.functional as F
from dataclasses import dataclass

@dataclass
class Cfg:
    vocab: int = 32000; n_layer: int = 14; d: int = 896; n_head: int = 14; n_kv: int = 7; ffn: int = 2432; ctx: int = 1024; theta: float = 10000.0; eps: float = 1e-5

class RMS(nn.Module):
    def __init__(s, d, eps): super().__init__(); s.weight = nn.Parameter(torch.ones(d)); s.eps = eps
    def forward(s, x): return (x.float() * torch.rsqrt(x.float().pow(2).mean(-1, keepdim=True) + s.eps)).type_as(x) * s.weight

def rope_tables(c, device):
    hd = c.d // c.n_head; inv = 1.0 / (c.theta ** (torch.arange(0, hd, 2, device=device).float() / hd))
    f = torch.outer(torch.arange(c.ctx, device=device).float(), inv); e = torch.cat([f, f], -1)
    return e.cos(), e.sin()
def rot_half(x): a, b = x.chunk(2, -1); return torch.cat([-b, a], -1)
def rope(x, cos, sin): T = x.shape[2]; return x * cos[:T] + rot_half(x) * sin[:T]

class Attn(nn.Module):
    def __init__(s, c):
        super().__init__(); s.c = c; hd = c.d // c.n_head
        s.q_proj = nn.Linear(c.d, c.n_head * hd, bias=False); s.k_proj = nn.Linear(c.d, c.n_kv * hd, bias=False)
        s.v_proj = nn.Linear(c.d, c.n_kv * hd, bias=False); s.o_proj = nn.Linear(c.n_head * hd, c.d, bias=False)
    def forward(s, x, cos, sin):
        c = s.c; B, T, _ = x.shape; hd = c.d // c.n_head
        q = s.q_proj(x).view(B, T, c.n_head, hd).transpose(1, 2); k = s.k_proj(x).view(B, T, c.n_kv, hd).transpose(1, 2); v = s.v_proj(x).view(B, T, c.n_kv, hd).transpose(1, 2)
        q, k = rope(q, cos, sin), rope(k, cos, sin)
        r = c.n_head // c.n_kv; k = k.repeat_interleave(r, 1); v = v.repeat_interleave(r, 1)
        y = F.scaled_dot_product_attention(q, k, v, is_causal=True)
        return s.o_proj(y.transpose(1, 2).reshape(B, T, -1))

class MLP(nn.Module):
    def __init__(s, c):
        super().__init__(); s.gate_proj = nn.Linear(c.d, c.ffn, bias=False); s.up_proj = nn.Linear(c.d, c.ffn, bias=False); s.down_proj = nn.Linear(c.ffn, c.d, bias=False)
    def forward(s, x): return s.down_proj(F.silu(s.gate_proj(x)) * s.up_proj(x))

class Block(nn.Module):
    def __init__(s, c):
        super().__init__(); s.self_attn = Attn(c); s.mlp = MLP(c); s.input_layernorm = RMS(c.d, c.eps); s.post_attention_layernorm = RMS(c.d, c.eps)
    def forward(s, x, cos, sin):
        x = x + s.self_attn(s.input_layernorm(x), cos, sin)
        return x + s.mlp(s.post_attention_layernorm(x))

class Inner(nn.Module):
    def __init__(s, c):
        super().__init__(); s.embed_tokens = nn.Embedding(c.vocab, c.d); s.layers = nn.ModuleList([Block(c) for _ in range(c.n_layer)]); s.norm = RMS(c.d, c.eps)

class Nano(nn.Module):
    def __init__(s, c):
        super().__init__(); s.c = c; s.model = Inner(c); s.lm_head = nn.Linear(c.d, c.vocab, bias=False); s.lm_head.weight = s.model.embed_tokens.weight
        s.register_buffer("cos", torch.zeros(1), persistent=False); s.register_buffer("sin", torch.zeros(1), persistent=False)
        s.apply(s._init)
        for n, p in s.named_parameters():
            if n.endswith("o_proj.weight") or n.endswith("down_proj.weight"): nn.init.normal_(p, 0.0, 0.02 / math.sqrt(2 * c.n_layer))
    def _init(s, m):
        if isinstance(m, (nn.Linear, nn.Embedding)): nn.init.normal_(m.weight, 0.0, 0.02)
    def setup_rope(s, device): s.cos, s.sin = [t.to(torch.bfloat16) for t in rope_tables(s.c, device)]
    def forward(s, idx, targets=None):
        x = s.model.embed_tokens(idx)
        for b in s.model.layers: x = b(x, s.cos, s.sin)
        logits = s.lm_head(s.model.norm(x))
        if targets is None: return logits
        return F.cross_entropy(logits.float().view(-1, logits.size(-1)), targets.view(-1))
    def n_params(s): return sum(p.numel() for p in s.parameters())
