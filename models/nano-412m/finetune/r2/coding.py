"""Round-2 coding rows. Hidden goal line in <think> for builds/edits; edits = only changed lines (never a rewrite);
'finish it' = only the missing rest; vague requests -> a small game, said in one line. All code blocks closed, with a language."""
import random, re
from games import GAMES, HELD
def C(cat, *t): return {"cat": cat, "messages": [{"role": "user" if i % 2 == 0 else "assistant", "content": x} for i, x in enumerate(t)]}
def cb(lang, code): return f"```{lang}\n{code}\n```"
ASK = ["make me a {d}", "make a {d} in html", "can you code a {d}?", "build me a {d}", "i want a {d} website", "html {d} pls", "code a simple {d}", "write a {d} game in html",
       "create a {d} page", "could you make a {d} for me", "{d} in html please", "make a quick {d}", "can i get a {d}? one file", "i need a {d} for my little brother"]
VAGUE = ["write me html code", "make something cool", "code me anything", "make a fun html page", "surprise me with a website", "i'm bored, make me something",
         "make a website", "write some code", "can you make a game", "make me a game", "build something fun in html", "give me some html", "make an html file",
         "code something", "make a little web thing", "show me what you can build", "make a game i can play on my phone"]
INTRO = ["Here's a small {n} in one HTML file. Save it as `game.html` and open it in your browser.", "I made a {n}. Everything's in this one file, just save it and open it.",
         "Here's a {n}. Save it as an .html file and open it.", "A quick {n}, all in one file:"]
OUTRO = ["", "", "Want me to change the colors or add something?", "Tell me if you want it harder or with a score.", "Want anything changed?"]
def build_rows(rng, n_explicit=240, n_vague=90):
    R = []
    for _ in range(n_explicit):
        g = rng.choice(GAMES); name, page = g(rng); q = rng.choice(ASK).format(d=name)
        ans = f"<think>\nthey want a {name}. one html file, short and working.\n</think>\n" + rng.choice(INTRO).format(n=name) + "\n" + cb("html", page) + ("\n" + rng.choice(OUTRO) if rng.random() < 0.5 else "")
        R.append(C("code_game", q, ans.rstrip()))
    for _ in range(n_vague):
        g = rng.choice(GAMES); name, page = g(rng); q = rng.choice(VAGUE)
        why = rng.choice([f"they didn't say what to build. a small game is a fun default: a {name}.", f"no clear goal given, so I'll pick something small and playable: a {name}.",
                          f"vague request. I'll make a {name}, it's short and fun, and say what I picked."])
        ans = f"<think>\n{why}\n</think>\n" + rng.choice(["You didn't say what kind, so I made a {n}.", "No specific idea given, so here's a {n} you can play.", "I picked a {n} for you."]).format(n=name) + " Save it as `game.html` and open it.\n" + cb("html", page) + "\n" + rng.choice(["Want something else instead? Just tell me what.", "If you had something else in mind, tell me and I'll make that.", ""])
        R.append(C("code_game", q, ans.rstrip()))
    return R
# ---------- edits: only the changed lines ----------
COLORS = {"red": "#e63946", "green": "#2a9d8f", "blue": "#3a86ff", "purple": "#8338ec", "orange": "#fb8500", "pink": "#ef476f", "black": "#111", "teal": "#118ab2"}
def edits(rng, page):
    L = page.split("\n"); out = []
    def ln(pat):
        for i, l in enumerate(L, 1):
            if re.search(pat, l): return i, l
        return None, None
    i, l = ln(r"^button \{"); m = re.search(r"background: (#[0-9a-f]+);", l or "")
    if m:
        cname = rng.choice(list(COLORS)); new = l.replace(m.group(1), COLORS[cname])
        out += [(rng.choice([f"make the buttons {cname}", f"can the buttons be {cname}", f"change button color to {cname}", f"{cname} buttons pls"]), f"they want {cname} buttons. only the button background changes.", [(i, l, new)], f"{cname.capitalize()} buttons:")]
        out += [(rng.choice(["make it pop", "it's too plain", "make it look cooler", "make the colors better"]), "they want it to stand out more. a brighter button color is the smallest visible change.", [(i, l, l.replace(m.group(1), rng.choice(["#ff006e", "#fb5607", "#8338ec"])))], "I made the buttons a brighter color:")]
        new2 = re.sub(r"font-size: \d+px", "font-size: 22px", l); new2 = re.sub(r"padding: [^;]+;", "padding: 16px 26px;", new2)
        out += [(rng.choice(["make the buttons bigger", "buttons are too small", "my little brother can't press the buttons", "bigger buttons"]), "they want bigger, easier buttons. bigger font and padding on the button rule.", [(i, l, new2)], "Bigger buttons, with bigger text and more padding:")]
        out += [(rng.choice(["make the buttons round", "rounder buttons", "make the buttons circles-ish"]), "they want rounder buttons. raise the border radius.", [(i, l, re.sub(r"border-radius: \d+px", "border-radius: 30px", l))], "Rounder buttons:")]
    i, l = ln(r"^body \{")
    if i:
        dark = re.sub(r"background: [^;]+;", "background: #121212;", l); dark = re.sub(r"color: [^;]+;", "color: #eee;", dark)
        out += [(rng.choice(["make it dark mode", "dark background please", "can it be dark", "too bright, make it dark"]), "they want a dark look. change the page background and text color in the body rule.", [(i, l, dark)], "Dark mode: dark background, light text.")]
        out += [(rng.choice(["change the font", "use a nicer font", "different font pls"]), "they want a different font. change font-family in the body rule.", [(i, l, l.replace("font-family: sans-serif", "font-family: 'Trebuchet MS', sans-serif"))], "Switched to Trebuchet MS:")]
        out += [(rng.choice(["make everything bigger", "the text is too small", "i can't read it, bigger"]), "they want everything easier to read. add a bigger base font size to the body.", [(i, l, l.replace(" }", " font-size: 20px; }"))], "Bigger text everywhere:")]
    i, l = ln(r"^<h1>"); 
    if i:
        newt = rng.choice(["My Game", "Play Time", "Fun Zone", "Let's Play!", "Game On"])
        out += [(rng.choice([f"change the title to {newt}", f"rename it to {newt}", f"call it {newt}", f"heading should say {newt}"]), f"they want the heading to say {newt}.", [(i, l, f"<h1>{newt}</h1>")], f"Renamed to {newt}:")]
    i, l = ln(r"setInterval\(move, \d+\)")
    if i:
        out += [(rng.choice(["make it faster", "too slow", "make it harder", "speed it up"]), "they want it harder. make the moving part move more often.", [(i, l, re.sub(r"\d+\)", "600)", l))], "Faster, so it's harder:")]
        out += [(rng.choice(["make it slower", "too fast for me", "make it easier"]), "they want it easier. make it move less often.", [(i, l, re.sub(r"\d+\)", "1500)", l))], "Slower, so it's easier:")]
    return out
def frag(old, new):
    """smallest changed piece of a line, widened to whole words / css values"""
    a = 0
    while a < min(len(old), len(new)) and old[a] == new[a]: a += 1
    b = 0
    while b < min(len(old), len(new)) - a and old[-1 - b] == new[-1 - b]: b += 1
    while a > 0 and old[a - 1] not in ";{>\"'(": a -= 1
    while b > 0 and old[len(old) - b] not in " ;}<\"')": b -= 1
    return old[a:len(old) - b].strip(), new[a:len(new) - b].strip()
def edit_rows(rng, n=260):
    R = []
    while len(R) < n:
        g = rng.choice(GAMES); name, page = g(rng); ops = edits(rng, page)
        if not ops: continue
        q, why, ch, say = rng.choice(ops)
        if rng.random() < 0.25:                                                     # vague "change it a bit" -> pick one small change, SAY what it was
            q = rng.choice(["change it a bit", "change something", "make it different", "tweak it", "make it better", "idk change it up"])
            why = "they didn't say what to change, so I'll make one small visible change and tell them what I did: " + why.split(". ", 1)[-1]
        lines = "\n".join(f"Line {i}: change `{o}` to `{w}`" for i, old, new in ch for o, w in [frag(old, new)])
        first = f"Here's a small {name} in one HTML file.\n" + cb("html", page)
        ans = f"<think>\n{why}\n</think>\n{say}\n{lines}\nEverything else stays the same."
        R.append(C("code_edit", rng.choice(ASK).format(d=name), first, q, ans))
    return R
# ---------- continue a cut-off page ----------
def continue_rows(rng, n=90):
    R = []
    for _ in range(n):
        g = rng.choice(GAMES); name, page = g(rng); L = page.split("\n"); k = rng.randint(len(L) // 3, len(L) - 3)
        cut = "\n".join(L[:k]); rest = "\n".join(L[k:])
        q = rng.choice(["add an ending", "finish it", "it stopped halfway", "the code got cut off", "continue", "you didn't finish", "where's the rest", "it's incomplete"])
        ans = f"<think>\nthe page stopped after line {k}. they want only the missing rest, not the whole file again.\n</think>\nHere's the rest, starting right after line {k}:\n" + cb("html", rest)
        R.append(C("code_continue", rng.choice(ASK).format(d=name), f"Here's a {name} in one HTML file.\n```html\n{cut}", q, ans))
    return R
# ---------- fix broken code fences in the old (LLM-written) code rows ----------
def fix_fences(text):
    t = re.sub(r"```(\w*)[ \t]+\n", r"```\1\n", text)                                         # spaces after the language tag
    t = re.sub(r"```([^`\n]+?)```", lambda m: "```\n" + m.group(1).strip() + "\n```", t)       # one-line fences
    def lang(code):
        if re.search(r"<\w+[^>]*>", code): return "html"
        if re.search(r"\bdef |\bprint\(|\bimport |:\n\s+", code): return "python"
        if re.search(r"\bfunction\b|\bconst\b|\blet\b|=>|console\.log", code): return "javascript"
        if re.search(r"[.#]?[\w-]+\s*\{[^}]*:\s*[^}]*\}", code) or re.fullmatch(r"\s*([\w-]+:\s*[^;\n]+;\s*)+", code): return "css"
        return "text"
    parts = t.split("```")
    if len(parts) % 2 == 0: t += "\n```"; parts = t.split("```")
    for j in range(1, len(parts), 2):
        if not re.match(r"[a-z]+\n", parts[j]): parts[j] = lang(parts[j]) + "\n" + parts[j].lstrip("\n")
        parts[j] = parts[j].rstrip() + "\n"
    return "```".join(parts)
if __name__ == "__main__":
    import json, collections
    rng = random.Random(5)
    R = build_rows(rng) + edit_rows(rng) + continue_rows(rng)
    open("coding_rows.jsonl", "w").write("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in R))
    print(len(R), collections.Counter(r["cat"] for r in R))
    print(fix_fences("```border-radius: 50%;```   \nThat makes a circle."))
    print(fix_fences("```python   \ndef add(a, b):\n    return a + b\n"))
    e = [r for r in R if r["cat"] == "code_edit"][3]; print("--- edit sample:\nU:", e["messages"][2]["content"], "\nX:", e["messages"][3]["content"])
