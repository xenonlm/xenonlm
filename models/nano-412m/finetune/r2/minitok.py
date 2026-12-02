"""pure-python byte-level BPE counter for the Nano tokenizer.json (for sizing data on the phone; the trainer uses the real tokenizers lib)"""
import json, re, functools, os
P = os.path.expanduser("~/xenon/models/nano-154M-v1/tokenizer.json")
_t = json.load(open(P)); RANK = {tuple(m) if isinstance(m, list) else tuple(m.split(" ")): i for i, m in enumerate(_t["model"]["merges"])}
SPECIAL = [a["content"] for a in _t.get("added_tokens", [])]
def _b2u():
    bs = list(range(ord("!"), ord("~") + 1)) + list(range(ord("¡"), ord("¬") + 1)) + list(range(ord("®"), ord("ÿ") + 1)); cs = bs[:]; n = 0
    for b in range(256):
        if b not in bs: bs.append(b); cs.append(256 + n); n += 1
    return dict(zip(bs, map(chr, cs)))
B2U = _b2u()
PAT = re.compile(r"""'s|'t|'re|'ve|'m|'ll|'d| ?[^\W\d_]+| ?\d+| ?[^\s\w]+|\s+(?!\S)|\s+""")
@functools.lru_cache(maxsize=200000)
def _bpe(word):
    parts = list(word)
    while len(parts) > 1:
        best = min(((RANK.get((parts[i], parts[i + 1]), 1e9), i) for i in range(len(parts) - 1)))
        if best[0] == 1e9: break
        i = best[1]; parts = parts[:i] + [parts[i] + parts[i + 1]] + parts[i + 2:]
    return len(parts)
def count(text):
    n = 0
    for chunk in re.split("(" + "|".join(re.escape(s) for s in SPECIAL) + ")", text):
        if chunk in SPECIAL: n += 1; continue
        for w in PAT.findall(chunk): n += _bpe("".join(B2U[b] for b in w.encode("utf-8")))
    return n
def row_tokens(r): return sum(count(f"<|im_start|>{m['role']}\n") + count(m["content"].strip()) + 2 for m in r["messages"])
if __name__ == "__main__":
    print(count("Hello world! what's the capital of France?"), count("<|im_start|>user\nhey<|im_end|>\n"))
