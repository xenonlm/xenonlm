"""Round-2 typo engine (user turns only, applied fresh every epoch so the model learns typo -> likely word, not fixed typos).
Covers any letter (first letter too), short words (hey -> bey), several typos per word, phone-keyboard slips, sound-alike spellings,
dropped vowels, merged/split words, missing apostrophes, slang, case and punctuation changes."""
import random, re
ROWS = ["qwertyuiop", "asdfghjkl", "zxcvbnm"]
POS = {c: (r, i) for r, row in enumerate(ROWS) for i, c in enumerate(row)}
def _near(c):
    if c.lower() not in POS: return c
    r, i = POS[c.lower()]; out = []
    for dr in (-1, 0, 1):
        rr = r + dr
        if 0 <= rr < 3:
            for di in (-1, 0, 1):
                ii = i + di + (0 if dr == 0 else (1 if dr > 0 and r == 0 else 0))
                if 0 <= ii < len(ROWS[rr]) and (dr, di) != (0, 0): out.append(ROWS[rr][ii])
    return out and random.choice(out) or c
SOUND = {"their": ["thier", "there", "they're"], "there": ["their", "ther"], "you're": ["your", "youre", "ur"], "your": ["you're", "ur", "yor"],
         "because": ["becuz", "bc", "cuz", "becasue", "beacuse"], "definitely": ["definately", "defintely", "deffo"], "receive": ["recieve"],
         "a lot": ["alot"], "separate": ["seperate"], "tomorrow": ["tommorow", "tmrw", "tomorow"], "probably": ["prolly", "probly"],
         "really": ["realy", "rly"], "though": ["tho"], "through": ["thru"], "people": ["ppl", "poeple"], "something": ["smth", "somthing"],
         "anything": ["anythin", "anyting"], "about": ["abt", "abuot"], "know": ["kno", "no"], "what": ["wat", "wht", "whta"], "with": ["wit", "w/"],
         "please": ["pls", "plz", "pleas"], "thanks": ["thx", "tnx", "thank"], "okay": ["ok", "k", "okk", "oky"], "hello": ["helo", "hllo", "hellp"],
         "hey": ["hy", "hwy", "jey", "bey", "heu", "hej", "heyy"], "hi": ["ji", "ho", "hii", "hu"], "bye": ["by", "bey", "byee", "bte"],
         "the": ["teh", "th", "tge"], "and": ["adn", "nd", "an"], "is": ["si", "ia"], "you": ["u", "yu", "yuo", "tou"], "are": ["r", "aer", "ar"],
         "why": ["y", "wy", "whu"], "how": ["hw", "hoe", "jow"], "can": ["cna", "csn"], "it's": ["its", "it"], "don't": ["dont", "dnt", "dotn"],
         "i'm": ["im", "i", "Im"], "can't": ["cant", "cnt"], "should": ["shud", "shoud"], "would": ["wud", "woud"], "could": ["cud", "coud"]}
def word_typo(w, rng=random):
    core = re.sub(r"\W", "", w)
    if not core: return w
    low = w.lower()
    if low in SOUND and rng.random() < 0.5: return rng.choice(SOUND[low])
    if not core.isalpha(): return w
    i = rng.randrange(len(w)); k = rng.random()
    if not w[i].isalpha(): return w
    if k < 0.35: return w[:i] + _near(w[i]) + w[i + 1:]                                   # wrong neighbouring key (first letter too)
    if k < 0.55 and len(w) > 2: return w[:i] + w[i + 1:]                                  # dropped letter
    if k < 0.70 and i < len(w) - 1: return w[:i] + w[i + 1] + w[i] + w[i + 2:]            # swapped letters
    if k < 0.82: return w[:i] + w[i] + w[i:]                                              # doubled letter
    if k < 0.92 and len(w) > 4: return w[0] + re.sub(r"[aeiou]", "", w[1:-1]) + w[-1]     # dropped vowels (txt speak)
    return w[:i] + _near(w[i]) + w[i:]                                                    # extra neighbouring key
def noisy(text, rng=random, level=None):
    """level: average share of words hit (default random 5-35%). Never touches code blocks or links."""
    if "```" in text or len(text) > 600: return text
    level = rng.uniform(0.05, 0.35) if level is None else level
    toks = text.split(" "); out = []
    for t in toks:
        if t.startswith("http") or "@" in t or not t: out.append(t); continue
        if rng.random() < level: t = word_typo(t, rng)
        if rng.random() < level * 0.3 and len(t) > 1: t = word_typo(t, rng)          # sometimes two typos in one word
        out.append(t)
    s = " ".join(out)
    if rng.random() < 0.15 and " " in s: j = rng.choice([m.start() for m in re.finditer(" ", s)]); s = s[:j] + s[j + 1:]   # merged words
    if rng.random() < 0.08: s = s.replace("'", "")
    r = rng.random()
    if r < 0.45: s = s.lower()
    elif r < 0.50: s = s.upper()
    if rng.random() < 0.5: s = s.rstrip(".?!")
    elif rng.random() < 0.15: s = s + rng.choice(["??", "?!", "...", "!!"])
    return s
if __name__ == "__main__":
    rng = random.Random(3)
    for q in ["hey", "hi", "bye", "what is the capital of France?", "can you help me with my homework please", "I'm sad because my friend moved away", "make me a counter in html"]:
        print(f"{q!r:45} -> {[noisy(q, rng, 0.6) for _ in range(4)]}")
