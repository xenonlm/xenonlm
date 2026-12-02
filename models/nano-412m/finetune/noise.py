"""Typo / slang noise for the USER side of fine-tune chats. Assistant text is never touched. Usage: noisy(text, rng) -> noisy text (about 1 edit per 8 words, plus occasional slang and casing)."""
import random
ADJ = {"a":"qsz","b":"vghn","c":"xdfv","d":"serfcx","e":"wsdr","f":"drtgvc","g":"ftyhbv","h":"gyujnb","i":"ujko","j":"huikmn","k":"jiolm","l":"kop","m":"njk","n":"bhjm","o":"iklp","p":"ol","q":"wa","r":"edft","s":"awedxz","t":"rfgy","u":"yhji","v":"cfgb","w":"qase","x":"zsdc","y":"tghu","z":"asx"}
SLANG = {"you":"u","your":"ur","are":"r","what":"wat","because":"cuz","please":"pls","thanks":"thx","right now":"rn","i don't know":"idk","to be honest":"tbh","going to":"gonna","want to":"wanna","by the way":"btw","laughing":"lol"}
def _typo(w, rng):
    if len(w) < 3 or not w.isalpha(): return w
    i = rng.randrange(1, len(w)); k = rng.choice("sdrp")
    if k == "s" and i < len(w) - 1: return w[:i] + w[i + 1] + w[i] + w[i + 2:]       # swap two letters
    if k == "d": return w[:i] + w[i + 1:]                                            # drop a letter
    if k == "r": return w[:i] + w[i] + w[i:]                                         # double a letter
    return w[:i] + rng.choice(ADJ.get(w[i].lower(), w[i])) + w[i + 1:]               # adjacent key
def noisy(text, rng=random):
    t = text
    if rng.random() < 0.35:
        for a, b in SLANG.items():
            if a in t.lower() and rng.random() < 0.6: t = t.replace(a, b)
    ws = t.split(" ")
    for i, w in enumerate(ws):
        if rng.random() < 0.125: ws[i] = _typo(w, rng)
    t = " ".join(ws)
    r = rng.random()
    if r < 0.25: t = t.lower().rstrip(".?!")
    elif r < 0.30: t = t.upper()
    elif r < 0.35: t = t.replace(" ", "", 1) if " " in t else t
    return t
if __name__ == "__main__":
    rng = random.Random(1)
    for q in ["what is the capital of france?", "can you help me with my homework please", "how are you doing today", "I want to learn how a rainbow works"]:
        print(q, "->", [noisy(q, rng) for _ in range(3)])

# ---- rare symbols and fancy letters (user side only) ----
FANCY = {"a":"àáâãäåāăąǎ","e":"èéêëēĕėęěə","i":"ìíîïĩīĭįǐ","o":"òóôõöøōŏőơ","u":"ùúûüũūŭůűų","n":"ñńņň","l":"łĺļľ","t":"ťţŧ","r":"řŕŗ","s":"šśşș","w":"ŵẁẃẅ","c":"çćĉċč","d":"ďđ","g":"ĝğġģ","y":"ýÿŷ","z":"žźż"}
KAOMOJI = ["ᕦ(ò_óˇ)ᕤ", "(╯°□°)╯︵ ┻━┻", "¯\\_(ツ)_/¯", "(づ｡◕‿‿◕｡)づ", "ʕ•ᴥ•ʔ", "(ಥ﹏ಥ)", "٩(◕‿◕)۶", "(¬_¬)", "ლ(ಠ益ಠლ)", "ღ", "☻︎", "★", "♪", "✿", "☆彡", "(ʘ‿ʘ)", "ヽ(´▽`)/", "(•̀ᴗ•́)و"]
def fancy(text, rng=random):
    out = []
    for c in text:
        low = c.lower()
        if low in FANCY and rng.random() < 0.6:
            f = rng.choice(FANCY[low]); out.append(f.upper() if c.isupper() else f)
        else: out.append(c)
    return "".join(out)
def with_symbols(text, rng=random):
    k = rng.choice(KAOMOJI); return rng.choice([f"{text} {k}", f"{k} {text}", f"{text}{k}", k + " " + text + " " + rng.choice(KAOMOJI)])

# ---- broad sampling: draw from whole Unicode blocks, so the data never depends on a fixed list ----
BLOCKS = [(0x2190, 0x21FF), (0x2200, 0x22FF), (0x2500, 0x257F), (0x2580, 0x25FF), (0x2600, 0x26FF), (0x2700, 0x27BF), (0x3040, 0x309F), (0x30A0, 0x30FF), (0x0370, 0x03FF), (0x0400, 0x04FF),
          (0x0590, 0x05FF), (0x0600, 0x06FF), (0x0900, 0x097F), (0x0E00, 0x0E7F), (0x1F300, 0x1F5FF), (0x1F600, 0x1F64F), (0x1F900, 0x1F9FF), (0x2800, 0x28FF), (0xFF21, 0xFF5A), (0x1D400, 0x1D7FF)]
ZALGO = [chr(c) for c in range(0x0300, 0x036F)]
LEET = {"a": "4", "e": "3", "i": "1", "o": "0", "s": "5", "t": "7"}
HOMOGLYPH = {"a": "а", "e": "е", "o": "о", "p": "р", "c": "с", "x": "х", "y": "у", "i": "і"}   # Cyrillic lookalikes
def rand_symbols(rng=random, n=None):
    s = []
    for _ in range(n or rng.randint(1, 6)):
        lo, hi = rng.choice(BLOCKS); c = chr(rng.randint(lo, hi))
        if c.isprintable() and not c.isspace(): s.append(c)
    return "".join(s)
def zalgo(text, rng=random): return "".join(c + "".join(rng.choice(ZALGO) for _ in range(rng.randint(0, 3))) if c.isalpha() else c for c in text)
def leet(text, rng=random): return "".join(LEET.get(c.lower(), c) if rng.random() < 0.7 else c for c in text)
def homoglyph(text, rng=random): return "".join(HOMOGLYPH.get(c, c) if rng.random() < 0.6 else c for c in text)
def zero_width(text, rng=random): return "".join(c + (rng.choice("​‌‍⁠") if rng.random() < 0.2 else "") for c in text)
def spaced(text, rng=random): return " ".join(text) if len(text) < 30 else text           # "h e l l o"
def stretch(text, rng=random): return "".join(c * rng.randint(2, 5) if c in "aeiouy" and rng.random() < 0.25 else c for c in text)
STYLES = [fancy, zalgo, leet, homoglyph, zero_width, spaced, stretch, lambda t, rng=random: t + " " + rand_symbols(rng), lambda t, rng=random: rand_symbols(rng) + " " + t, with_symbols]
def weird(text, rng=random): return rng.choice(STYLES)(text, rng)
