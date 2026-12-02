import random, re
KEY = {c: n for c, n in zip("qwertyuiopasdfghjklzxcvbnm", ["wa","qes","wrd","etf","rgy","thu","yio","uop","ip","sq","adw","sef","drg","fth","gyj","hku","jil","ko","xs","zcd","xvf","cbg","vnh","bmj","nk","mn"])}
SUBS = [(r"\byou're\b", "ur", .35), (r"\byou\b", "u", .35), (r"\byour\b", "ur", .35), (r"\bare\b", "r", .12), (r"\bwant to\b", "wanna", .4), (r"\bgoing to\b", "gonna", .4), (r"\bgot to\b", "gotta", .3), (r"\bkind of\b", "kinda", .3),
        (r"\bi don't know\b", "idk", .45), (r"\bbecause\b", "bc", .3), (r"\bto be honest\b", "tbh", .4), (r"\bplease\b", "pls", .35), (r"\bright now\b", "rn", .4), (r"\bnot gonna lie\b", "ngl", .4), (r"\bthanks\b", "thx", .25), (r"\bokay\b", "ok", .3),
        (r"\bby the way\b", "btw", .4), (r"\bwhat's up\b", "wassup", .3), (r"\bpeople\b", "ppl", .2), (r"\bhaha\b", "lol", .2), (r"\bthough\b", "tho", .25), (r"\bwith\b", "w", .05), (r"\bwithout\b", "w/o", .05), (r"\bvery\b", "so", .08)]
def typo(w, rng):
    if len(w) < 4 or not w.isalpha(): return w
    i = rng.randrange(1, len(w) - 1); op = rng.random()
    if op < .3: return w[:i] + w[i + 1] + w[i] + w[i + 2:] if i + 1 < len(w) else w                      # swap neighbours
    if op < .55: return w[:i] + w[i + 1:]                                                                 # drop a letter
    if op < .75: return w[:i] + w[i] + w[i:]                                                              # double a letter
    c = w[i].lower(); n = KEY.get(c); return w[:i] + (rng.choice(n) if n else c) + w[i + 1:]               # neighbouring key
def noisy_text(t, rng):
    if len(t) > 400 or "\n" in t.strip()[:0]: return t
    if rng.random() < .6: t = t.lower()
    for pat, rep, p in SUBS:
        if rng.random() < p: t = re.sub(pat, rep, t, flags=re.I)
    if rng.random() < .5: t = re.sub(r"\b(i)'m\b", "im", re.sub(r"\b(don|can|didn|doesn|isn|won|wasn|couldn|wouldn|aren|haven|hasn)'t\b", lambda m: m.group(1) + "t", t, flags=re.I), flags=re.I); t = re.sub(r"\b(that|what|it|here|there|let)'s\b", lambda m: m.group(1) + "s", t, flags=re.I)
    words = t.split(" ")
    words = [typo(w, rng) if rng.random() < .03 else w for w in words]; t = " ".join(words)
    if rng.random() < .05: t = re.sub(r"\b(so|no|hey|hi|yes|yeah|please|pls|why|love|okay|ok)\b", lambda m: m.group(1) + m.group(1)[-1] * rng.randint(2, 4), t, count=1, flags=re.I)
    if rng.random() < .85: t = re.sub(r"[.!]+$", "", t.rstrip())
    if t.endswith("?") and rng.random() < .5: t = t[:-1]
    return t
def noisy_conv(conv, seed):
    rng = random.Random(seed); out = []; changed = False
    for r, t in conv:
        if r == "user" and rng.random() < .85:
            n = noisy_text(t, rng); changed = changed or n != t; out.append((r, n))
        else: out.append((r, t))
    return out if changed else None
