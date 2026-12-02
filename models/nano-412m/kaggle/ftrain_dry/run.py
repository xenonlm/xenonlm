import os; os.environ['DATATEST']='1'


"""LoRA fine-tune of the Xenon-Nano 412M base on the persona data (Kaggle T4, fp16). Own tiny LoRA (no peft). Writes /kaggle/working/ft/{model.safetensors (merged, bf16), config.json, lora.safetensors} and ft_report.md.
Env: SMOKE=1 (tiny random model on CPU or GPU, checks the code path), EPOCHS (default 2), LR (2e-4), RANK (64), MICRO (8)."""
import os, sys, glob, json, math, random, time, torch, torch.nn as nn, torch.nn.functional as F
from torch.utils.checkpoint import checkpoint
from safetensors.torch import load_file, save_file
from tokenizers import Tokenizer
E = os.environ.get; SMOKE = E("SMOKE") == "1"; EPOCHS = int(E("EPOCHS", 2)); LR = float(E("LR", 2e-4)); RANK = int(E("RANK", 64)); ALPHA = RANK * 2; MICRO = int(E("MICRO", 8)); ACC = int(E("ACC", 2)); MAXLEN = 512
dev = "cuda" if torch.cuda.is_available() else "cpu"; random.seed(0); torch.manual_seed(0)
def find(pat): g = glob.glob(f"/kaggle/input/**/{pat}", recursive=True); return g[0] if g else None
sys.path.insert(0, os.path.dirname(find("model.py")))
from model import Nano, Cfg
tokp = find("tokenizer.json"); tok = Tokenizer.from_file(tokp); IM_E = 2; NL = tok.encode("\n").ids
OUT = "/kaggle/working/ft"; os.makedirs(OUT, exist_ok=True)

# ---------------- data ----------------
def norm(t): return t.replace("\u2019", "'").replace("\u2018", "'").replace("\u201c", '"').replace("\u201d", '"').replace(" \u2014 ", ", ").replace("\u2014", "-")
def encode(msgs):
    ids, lab = [], []
    msgs = [dict(m, content=norm(m["content"])) for m in msgs]
    for m in msgs:
        head = tok.encode(f"<|im_start|>{m['role']}\n").ids; body = tok.encode(m["content"].strip()).ids + [IM_E]
        ids += head + body + NL; lab += [-100] * len(head) + (body if m["role"] == "assistant" else [-100] * len(body)) + [-100] * len(NL)
    return ids[:MAXLEN], lab[:MAXLEN]
def load_rows(name): p = find(name); return [json.loads(l) for l in open(p)] if p else []
if SMOKE:
    rows = [{"cat": "x", "messages": [{"role": "user", "content": "hey"}, {"role": "assistant", "content": "hey! what's up?"}]}] * 64; val_rows = rows[:8]; held_rows = rows[:8]
else:
    rows, val_rows, held_rows = load_rows("train.jsonl") + load_rows("train2.jsonl") + load_rows("train3.jsonl"), load_rows("val.jsonl") + load_rows("val2.jsonl") + load_rows("val3.jsonl"), load_rows("held.jsonl")
    print("rows: train", len(rows), "val", len(val_rows), "held", len(held_rows), flush=True)

from fractions import Fraction as _Fr
def fx(x):
    x = _Fr(x); t = f"{float(x):.4f}".rstrip("0").rstrip("."); return t if t not in ("", "-") else "0"
def mul_steps(a, b):
    """a x b in small steps (tens + ones); returns (text, value) with every step easy to do"""
    a, b = _Fr(a), _Fr(b)
    if b == int(b) and b >= 10 and int(b) % 10 and a == int(a):
        t, o = int(b) // 10 * 10, int(b) % 10; x, y = a * t, a * o; return f"{fx(a)} x {int(b)} = {fx(a)} x {t} + {fx(a)} x {o} = {fx(x)} + {fx(y)} = {fx(x + y)}", x + y
    if a == int(a) and a >= 10 and int(a) % 10 and (b != int(b) or b < 10):
        t, o = int(a) // 10 * 10, int(a) % 10; x, y = t * b, o * b; return f"{int(a)} x {fx(b)} = {t} x {fx(b)} + {o} x {fx(b)} = {fx(x)} + {fx(y)} = {fx(x + y)}", x + y
    return f"{fx(a)} x {fx(b)} = {fx(a * b)}", a * b
def _rc(a, b, op, r): return ""                                       # round 2: no "rough check" lines (the model copied the pattern but could not compute it)
def _places(n):
    """818 -> [800, 10, 8] (only non-zero parts)"""
    s = str(n); return [int(d) * 10 ** (len(s) - 1 - k) for k, d in enumerate(s) if d != "0"]
def arith_think(op, a, b, r):
    if op in "+-" and b >= 10 and len(_places(b)) > 1:
        cur = a; steps = []
        for part in _places(b):
            nxt = cur + part if op == "+" else cur - part; steps.append(f"{cur} {op} {part} = {nxt}"); cur = nxt
        word = "add" if op == "+" else "take away"
        return f"{a} {op} {b}: split {b} into {' + '.join(map(str, _places(b)))} and {word} one part at a time.\n" + "\n".join(steps) + f"\nso {a} {op} {b} = {r}."
    if op in "+-": return f"{a} {op} {b} = {r}."
    if op == "*":
        txt, v = mul_steps(a, b); return txt
    q10 = r // 10 * 10
    if q10: rem = a - b * q10; return f"{a} / {b}: how many {b}s fit in {a}? try {q10}: {b} x {q10} = {b * q10}, left over {a} - {b * q10} = {rem}. {rem} / {b} = {rem // b}. so {q10} + {rem // b} = {r}."
    return f"{a} / {b}: {b} x {r} = {b * r}, so the answer is {r}."
def pct_think(p, N, v):
    u = _Fr(N, 100); txt, val = mul_steps(p, u); pr = round(p / 10) * 10
    head = f"{p}% of {N}. first 1% of {N} = {N} / 100 = {fx(u)}. then {txt}."
    if p % 10 == 0 and p >= 10: ten = _Fr(N, 10); return head + f"\nCheck another way: 10% of {N} = {fx(ten)}, and {p // 10} x {fx(ten)} = {fx(ten * (p // 10))}."
    return head

# ---------------- percentages (exact arithmetic, generated here so the answers are always right) ----------------
def fmt(x): x = round(x + 1e-9, 2); return str(int(x)) if abs(x - int(x)) < 1e-9 else f"{x:.2f}".rstrip("0").rstrip(".")
def money(x): x = round(x + 1e-9, 2); return str(int(x)) if abs(x - int(x)) < 1e-9 else f"{x:.2f}"
HELD_PCT = {17, 43, 67, 83}
def percent_rows(rng, n):
    out = []; pcts = [1, 2, 4, 5, 8, 10, 12, 15, 17, 20, 25, 30, 33, 35, 40, 43, 45, 50, 60, 65, 67, 70, 75, 80, 83, 85, 90, 95, 100, 150, 200]
    things = ["", "", "", " of 200", ""]
    for _ in range(n):
        k = rng.randrange(7); p = rng.choice(pcts); held = p in HELD_PCT; N = rng.choice([20, 40, 50, 60, 80, 100, 120, 150, 200, 240, 250, 300, 400, 500, 800, 1000, 36, 90, 45, 75, 360])
        pw = rng.choice([f"{p}%", f"{p} percent", f"{p} %"])
        if k == 0:
            q = rng.choice([f"what is {pw} of {N}?", f"{pw} of {N}?", f"whats {pw} of {N}", f"what's {pw} of {N}", f"Calculate {pw} of {N}.", f"find {pw} of {N}"]); v = N * p / 100
            th = pct_think(p, N, v)
            a = f"<think>\n{th}\n</think>\n" + f"{p}% of {N} is {fmt(v)}."; a0 = a
            a = a0
        elif k == 1:
            A = rng.choice([a_ for a_ in range(1, N) if (a_ * 100 / N) == int(a_ * 100 / N)] or [N // 2]); v = A * 100 / N
            q = rng.choice([f"what percent is {A} of {N}?", f"{A} is what percent of {N}?", f"{A} out of {N} is what percent", f"what % is {A} of {N}"]); a = f"{A} is {fmt(v)}% of {N}. ({A} / {N} x 100 = {fmt(v)})"; held = False
        elif k == 2:
            q = rng.choice([f"increase {N} by {pw}", f"what is {N} plus {pw}?", f"{N} goes up {pw}. what is it now?"]); v = N * (1 + p / 100); a = f"{N} + {p}% is {fmt(v)}. ({p}% of {N} is {fmt(N * p / 100)}, then {N} + {fmt(N * p / 100)} = {fmt(v)})"
        elif k == 3:
            q = rng.choice([f"decrease {N} by {pw}", f"what is {N} minus {pw}?", f"{N} drops {pw}. what is it now?"]); v = N * (1 - p / 100)
            if p > 100: continue
            a = f"{N} - {p}% is {fmt(v)}. ({p}% of {N} is {fmt(N * p / 100)}, then {N} - {fmt(N * p / 100)} = {fmt(v)})"
        elif k == 4:
            if p >= 100: continue
            q = rng.choice([f"a shirt costs ${N} and is {pw} off. what do i pay?", f"{pw} discount on {N}, what's the price?", f"something is ${N}, sale is {pw} off. final price?"]); v = N * (1 - p / 100); a = f"You pay ${money(v)}. The discount is ${money(N * p / 100)} ({p}% of {N}), and {N} - {money(N * p / 100)} = {money(v)}."
        elif k == 5:
            q = rng.choice([f"how much is a {pw} tip on ${N}?", f"{pw} tip on {N}?", f"tip of {pw} for a ${N} bill"]); v = N * p / 100; a = f"The tip is ${money(v)}. ({p}% of {N} = {money(v)})"
        else:
            q = rng.choice([f"what is {pw} as a decimal?", f"{p}% as a fraction?", f"turn {pw} into a decimal"]); a = f"{p}% is {fmt(p / 100)} as a decimal, or {p}/100 as a fraction."
        if rng.random() < 0.3: q = q.lower().replace("what is", rng.choice(["wat is", "whats", "what is"])).rstrip("?")
        out.append(({"cat": "percent", "messages": [{"role": "user", "content": q}, {"role": "assistant", "content": a}]}, held))
    return out
_r = random.Random(11); _pr = percent_rows(_r, 900)
if not SMOKE:
    rows += [r for r, h in _pr if not h]; held_rows += [r for r, h in _pr if h]
    print("percent rows added:", sum(1 for r, h in _pr if not h), "held", sum(1 for r, h in _pr if h), flush=True)


# ---------------- arithmetic in MANY phrasings (the same math must work however it is asked); exact answers ----------------
ONES = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(); TENS = {20: "twenty", 30: "thirty", 40: "forty", 50: "fifty", 60: "sixty", 70: "seventy", 80: "eighty", 90: "ninety"}
def words(n): return ONES[n] if n < 20 else (TENS[n] if n % 10 == 0 else f"{TENS[n // 10 * 10]}-{ONES[n % 10]}") if n < 100 else str(n)
def arith_rows(rng, n):
    out = []
    for _ in range(n):
        st = rng.randrange(40); held = st in (30, 31, 32, 33, 34, 35)        # these six phrasing styles are only used for testing
        a, b = rng.randint(2, 99), rng.randint(2, 12 if rng.random() < .6 else 99); op = rng.choice("+-*/"); sym = {"+": rng.choice(["+"]), "-": "-", "*": rng.choice(["x", "×", "*", "X"]), "/": rng.choice(["/", "÷"])}[op]
        w = {"+": rng.choice(["plus", "+", "added to"]), "-": rng.choice(["minus", "-", "take away"]), "*": rng.choice(["times", "multiplied by", "x"]), "/": rng.choice(["divided by", "over", "/"])}[op]
        if op == "/": a = b * rng.randint(2, 25)
        if op == "-" and b > a: a, b = b, a
        r = {"+": a + b, "-": a - b, "*": a * b, "/": a // b}[op]; eq = f"{a} {'x' if op == '*' else '/' if op == '/' else op} {b} = {r}"
        ans = rng.choice([f"{eq}.", f"{r}.", f"It's {r}.", f"{eq}", f"{a} {w if w.isalpha() else {'+': 'plus', '-': 'minus', '*': 'times', '/': 'divided by'}[op]} {b} is {r}."])
        verb = {"+": "add", "-": "subtract", "*": "multiply", "/": "divide"}[op]
        if st < 6: q = f"{a} {sym} {b}" + rng.choice(["", " =", " = ?", "?", " =?"])
        elif st < 12: q = rng.choice(["what is", "whats", "what's", "calculate", "how much is", "solve", "tell me", "work out"]) + f" {a} {w} {b}" + rng.choice(["", "?"])
        elif st < 15: q = rng.choice(["what is", "whats", "calculate"]) + f" {words(a)} {w} {words(b)}" + rng.choice(["", "?"]) if a < 100 and b < 100 else f"{a} {sym} {b}"
        elif st < 18:
            q = {"+": f"add {a} and {b}", "-": f"subtract {b} from {a}", "*": f"multiply {a} by {b}", "/": f"divide {a} by {b}"}[op]
        elif st < 21: q = {"+": f"the sum of {a} and {b}", "-": f"the difference between {a} and {b}", "*": f"{b} groups of {a}, how many in total?", "/": f"{a} split into {b} equal parts, how big is each part?"}[op]
        elif st < 24: q = {"+": f"I have {a} apples and get {b} more. how many now?", "-": f"I have {a} sweets and eat {b}. how many are left?", "*": f"each box holds {a} pens. how many in {b} boxes?", "/": f"{a} cookies shared equally between {b} kids. how many each?"}[op]; ans = rng.choice([f"{r}. ({eq})", f"{r}, because {eq}."])
        elif st < 27: q = f"{a} {w} {b} equals?"
        elif st < 30: q = f"hey quick one, {a} {sym} {b}" + rng.choice(["", " lol", "?"])
        elif st == 30: q = {"+": f"the total of {a} and {b}", "-": f"{a} take away {b}", "*": f"the product of {a} and {b}", "/": f"{a} shared between {b}"}[op]
        elif st == 31: q = {"+": f"{a} and {b} together", "-": f"{a} less {b}", "*": f"{a} lots of {b}", "/": f"how many {b}s fit in {a}"}[op]
        elif st == 32: q = f"can u tell me what {words(a) if a < 100 else a} {w} {words(b) if b < 100 else b} comes to"
        elif st == 33: q = f"subtract {b} from {a} for me" if op == "-" else f"{verb} {a} and {b} for me" if op in "+" else f"{verb} {a} by {b} for me"
        elif st == 34: q = f"I need {a} {sym} {b} for homework"
        elif st == 35: q = f"is {a} {sym} {b} equal to {r + rng.choice([-2, -1, 1, 2, 10])}?"; ans = f"No. {eq}."
        elif st == 36:
            x = rng.randint(2, 40); b2 = rng.randint(2, 30); q = rng.choice([f"x + {b2} = {x + b2}, find x", f"solve for x: x + {b2} = {x + b2}", f"x - {b2} = {x - b2}. what is x?"] if True else []); ans = f"x = {x}. " + (f"Subtract {b2} from both sides." if "+" in q else f"Add {b2} to both sides.")
        elif st == 37: x = rng.randint(2, 30); m = rng.randint(2, 9); q = rng.choice([f"{m}x = {m * x}, what is x?", f"solve {m}x = {m * x}"]); ans = f"x = {x}. Divide both sides by {m}."
        elif st == 38:
            m = rng.randint(2, 15); q = rng.choice([f"what is {m}²?", f"{m} squared", f"square of {m}", f"{m}^2"]); ans = rng.choice([f"{m}² = {m * m}.", f"{m * m}.", f"{m} squared is {m * m}."])
        else:
            m = rng.randint(2, 60) * 2; q = rng.choice([f"half of {m}", f"½ of {m}", f"what is half of {m}?", f"1/2 of {m}", f"double {m // 2}"]); ans = f"{m // 2}." if "double" not in q else f"{m}."
        if rng.random() < 0.25: q = q.lower().rstrip("?")
        if st < 36 and st != 35: ans = "<think>\n" + arith_think(op, a, b, r) + "\n</think>\n" + ans
        out.append(({"cat": "arith", "messages": [{"role": "user", "content": q}, {"role": "assistant", "content": ans}]}, held))
    return out
_ar = arith_rows(_r, 1800)
if not SMOKE:
    rows += [r for r, h in _ar if not h]; held_rows += [r for r, h in _ar if h]
    print("arith rows added:", sum(1 for r, h in _ar if not h), "held", sum(1 for r, h in _ar if h), flush=True)

# ---------------- coding: (1) explain what code does, (2) apply the user's change requests as LINE EDITS (never a full rewrite). All generated with exact logic. ----------------
COLORS = ["red", "blue", "green", "black", "white", "orange", "purple", "pink", "gray", "yellow", "teal", "navy", "coral", "gold", "brown", "tomato"]
HELD_COLORS = {"teal", "coral"}                      # only used in the test set
FB = "```"
def cb(lang, code): return f"{FB}{lang}\n{code}\n{FB}"
# ---- (1) teaching: topic -> (question variants, answer) ----
KB = [
 (["how to make a header", "how do i make a heading in html", "html heading tags", "what tag makes a title on a page", "how to make big text in html"],
  "Use heading tags. `<h1>` is the biggest and `<h6>` the smallest.\n" + cb("html", "<h1>Main title</h1>\n<h2>Subtitle</h2>\n<h3>Smaller</h3>") + "\nUse one `<h1>` per page for the main title."),
 (["how do i make a paragraph in html", "what is the p tag", "html text tag"], "Use the `<p>` tag for a paragraph of text.\n" + cb("html", "<p>This is a paragraph.</p>")),
 (["how to make a link in html", "how do i add a link", "what does the a tag do", "html link"], "Use the `<a>` tag. The `href` says where the link goes.\n" + cb("html", '<a href="https://example.com">Click here</a>')),
 (["how do i add an image in html", "html image tag", "how to show a picture on a page"], "Use `<img>`. `src` is the picture file and `alt` is a short description for people who can't see it.\n" + cb("html", '<img src="cat.png" alt="A cat">')),
 (["how to make a list in html", "html bullet points", "how do i make a numbered list"], "Use `<ul>` for bullets and `<ol>` for numbers. Each item goes in an `<li>`.\n" + cb("html", "<ul>\n  <li>Apples</li>\n  <li>Bananas</li>\n</ul>")),
 (["how to make a button in html", "html button", "how do i add a button"], "Use the `<button>` tag.\n" + cb("html", "<button>Click me</button>") + "\nTo make it do something you add JavaScript, for example an `onclick`."),
 (["how to make a text box in html", "html input", "how do i make an input field"], "Use `<input>`. The `type` changes what it is: `text`, `password`, `number`, `checkbox` and more.\n" + cb("html", '<input type="text" placeholder="Your name">')),
 (["how to make a form in html", "what is the form tag"], "A `<form>` wraps inputs and a submit button.\n" + cb("html", '<form>\n  <input type="text" name="name">\n  <button type="submit">Send</button>\n</form>')),
 (["how to make a table in html", "html table"], "A table uses `<table>`, rows `<tr>`, header cells `<th>` and normal cells `<td>`.\n" + cb("html", "<table>\n  <tr><th>Name</th><th>Age</th></tr>\n  <tr><td>Sam</td><td>12</td></tr>\n</table>")),
 (["what is a div", "what does div do in html", "div vs span"], "`<div>` is a box that groups other elements and starts on a new line. `<span>` groups a bit of text inside a line and does not break it."),
 (["how to make text bold in html", "how do i make text italic", "html bold"], "Use `<strong>` for bold and `<em>` for italic.\n" + cb("html", "<strong>Bold</strong> and <em>italic</em>")),
 (["how do i start a new line in html", "what does br do", "html line break"], "`<br>` makes a line break. `<hr>` draws a horizontal line. Neither needs a closing tag."),
 (["how do i add a comment in html", "html comments"], "Write it between `<!--` and `-->`. The browser ignores it.\n" + cb("html", "<!-- this is a note -->")),
 (["what is the basic structure of an html page", "html boilerplate", "how do i start an html file"], "Every page has this shape:\n" + cb("html", "<!DOCTYPE html>\n<html>\n<head>\n  <title>My page</title>\n</head>\n<body>\n  <h1>Hello</h1>\n</body>\n</html>") + "\n`<head>` holds info about the page and `<body>` holds what people see."),
 (["how do i use css in html", "how to link a css file", "how do i add style to my page"], "Either link a file in `<head>`:\n" + cb("html", '<link rel="stylesheet" href="style.css">') + "\nor put rules inside a `<style>` tag."),
 (["how to change the background color in css", "css background color", "how do i make the background black"], "Use the `background` property (or `background-color`).\n" + cb("css", "body {\n  background: black;\n}")),
 (["how to change text color in css", "css text color", "how do i make text red"], "Use the `color` property.\n" + cb("css", "p {\n  color: red;\n}")),
 (["how to change font size in css", "css font size", "how do i make text bigger"], "Use `font-size`.\n" + cb("css", "h1 {\n  font-size: 32px;\n}")),
 (["how do i center text in css", "css center text", "text-align"], "Use `text-align: center;`.\n" + cb("css", "h1 {\n  text-align: center;\n}")),
 (["what is the difference between margin and padding", "margin vs padding", "css margin padding"], "`padding` is the space inside an element, between its content and its border. `margin` is the space outside it, between it and other elements."),
 (["how do i add a border in css", "css border", "how to make a border around a box"], "Use `border` with a size, a style and a color.\n" + cb("css", "div {\n  border: 2px solid black;\n}")),
 (["how to make rounded corners in css", "css border radius", "how do i round a box"], "Use `border-radius`. A bigger number is rounder.\n" + cb("css", "button {\n  border-radius: 8px;\n}")),
 (["what is the difference between a class and an id", "css class vs id", "how do i select a class in css"], "A class can be used on many elements and is selected with a dot: `.card`. An id is for one element only and is selected with a hash: `#menu`.\n" + cb("css", ".card {\n  color: blue;\n}\n#menu {\n  color: red;\n}")),
 (["what does display flex do", "how do i use flexbox", "css flex"], "`display: flex;` puts the children of a box in a row and lets you line them up.\n" + cb("css", ".row {\n  display: flex;\n  justify-content: center;\n}")),
 (["how do i change something when the mouse is over it", "css hover", "what is hover"], "Use the `:hover` selector.\n" + cb("css", "button:hover {\n  background: gray;\n}")),
 (["what is px in css", "css units", "px vs percent"], "`px` is a fixed size in pixels. `%` is a share of the parent's size. `em` is relative to the font size."),
 (["how do i set width and height in css", "css width", "how do i make a box bigger"], "Use `width` and `height`.\n" + cb("css", "div {\n  width: 200px;\n  height: 100px;\n}")),
 (["what is the difference between let and const in javascript", "js let const", "how do i make a variable in javascript"], "`let` makes a variable you can change later. `const` makes one that stays the same.\n" + cb("js", "let score = 0;\nconst name = 'Sam';")),
 (["how do i print something in javascript", "console.log", "how to show output in js"], "Use `console.log`. It shows in the browser console.\n" + cb("js", "console.log('Hello');")),
 (["how do i make a function in javascript", "js function"], "Use the `function` keyword.\n" + cb("js", "function greet(name) {\n  return 'Hi ' + name;\n}")),
 (["how does an if statement work in javascript", "js if else"], "`if` runs code only when the condition is true. `else` runs when it is not.\n" + cb("js", "if (age >= 18) {\n  console.log('adult');\n} else {\n  console.log('kid');\n}")),
 (["how do i make a for loop in javascript", "js for loop"], "A `for` loop repeats code. This one counts from 1 to 5:\n" + cb("js", "for (let i = 1; i <= 5; i++) {\n  console.log(i);\n}")),
 (["how do i run code when a button is clicked", "js click event", "addEventListener"], "Find the button, then listen for the click.\n" + cb("js", "const btn = document.getElementById('btn');\nbtn.addEventListener('click', () => {\n  alert('Clicked!');\n});")),
 (["how do i change text on the page with javascript", "getElementById", "how do i change an element with js"], "Find the element, then set its `textContent`.\n" + cb("js", "document.getElementById('title').textContent = 'New title';")),
 (["how do i make an array in javascript", "js array"], "An array is a list inside square brackets.\n" + cb("js", "const fruits = ['apple', 'banana'];\nfruits.push('kiwi');\nconsole.log(fruits[0]);") + "\nThe first item is at index 0."),
 (["how do i print in python", "python print", "how to show text in python"], "Use `print()`.\n" + cb("python", "print('Hello')")),
 (["how do i make a variable in python", "python variables"], "Just give it a name and a value.\n" + cb("python", "age = 12\nname = 'Sam'")),
 (["how does if else work in python", "python if statement"], "Python uses a colon and indentation.\n" + cb("python", "if age >= 18:\n    print('adult')\nelse:\n    print('kid')")),
 (["how do i make a for loop in python", "python for loop", "how to repeat something in python"], "Use `for` with `range`. This counts 1 to 5:\n" + cb("python", "for i in range(1, 6):\n    print(i)") + "\n`range(1, 6)` stops before 6."),
 (["how do i make a function in python", "python def", "what does def do"], "`def` starts a function.\n" + cb("python", "def add(a, b):\n    return a + b\n\nprint(add(2, 3))")),
 (["how do i make a list in python", "python list"], "A list uses square brackets.\n" + cb("python", "fruits = ['apple', 'banana']\nfruits.append('kiwi')\nprint(fruits[0])") + "\nThe first item is index 0."),
 (["what is a dictionary in python", "python dict"], "A dictionary stores pairs of key and value.\n" + cb("python", "person = {'name': 'Sam', 'age': 12}\nprint(person['name'])")),
 (["how do i get input from the user in python", "python input"], "Use `input()`. It always gives back text.\n" + cb("python", "name = input('Your name? ')\nprint('Hi ' + name)")),
 (["how do i make a while loop in python", "python while"], "A `while` loop repeats as long as the condition is true.\n" + cb("python", "n = 3\nwhile n > 0:\n    print(n)\n    n = n - 1")),
 (["how do i add a comment in python", "python comments"], "Start the line with `#`. Python ignores it.\n" + cb("python", "# this is a note")),
 (["what does len do in python", "python len"], "`len()` gives how many items or characters something has.\n" + cb("python", "print(len('hello'))  # 5")),
 (["what is the difference between == and = in code", "= vs == in python"], "`=` puts a value in a variable. `==` asks whether two values are equal."),
 (["what is a bug", "what does debugging mean"], "A bug is a mistake in code that makes it do the wrong thing. Debugging is finding and fixing it."),
 (["what is a variable", "what is a function in code", "what is a loop"], None),
]
KB = [k for k in KB if k[1]]
KB += [(["what is a variable"], "A variable is a name that holds a value, like `age = 12`. You can change the value later."),
       (["what is a function"], "A function is a block of code with a name that you can run whenever you need it."),
       (["what is a loop"], "A loop repeats code. A `for` loop repeats a set number of times, a `while` loop repeats while a condition is true."),
       (["what is html", "what is html for"], "HTML is the language that builds the structure of a web page: headings, text, links, images."),
       (["what is css", "what is css for"], "CSS styles a page: colors, sizes, spacing and layout."),
       (["what is javascript", "what is js for"], "JavaScript makes a page do things: react to clicks, change text, check forms."),
       (["what is python"], "Python is a beginner-friendly programming language, used for scripts, data and AI.")]
def kb_rows(rng, n):
    out = []
    for _ in range(n):
        qs, a = rng.choice(KB); q = rng.choice(qs); r = rng.random()
        if r < 0.25: q = q.lower()
        if r > 0.8: q = rng.choice(["", "hey ", "quick q: ", "umm "]) + q + rng.choice(["", "?", " pls", " please"])
        elif not q.endswith("?") and q.split()[0] in ("how", "what", "why") and rng.random() < .5: q += "?"
        out.append({"cat": "code_explain", "messages": [{"role": "user", "content": q}, {"role": "assistant", "content": a}]})
    return out
# ---- (2) change requests as line edits ----
SELS = {"body": "the page", "h1": "the title", "p": "the text", "button": "the button", "a": "the link", "div": "the box", "h2": "the subtitle"}
NAMES = {"body": ["the page", "the background", "the body", "everything"], "h1": ["the title", "the heading", "h1", "the header"], "p": ["the text", "the paragraph", "p"], "button": ["the button", "button"], "a": ["the link", "links"], "div": ["the box", "the div"], "h2": ["the subtitle", "h2"]}
PROPS = {"background": ["background", "bg", "background color", "bg color"], "color": ["text color", "the color", "font color"], "font-size": ["font size", "text size"], "border": ["border"], "border-radius": ["corners"], "padding": ["padding"], "text-align": ["alignment"], "margin": ["margin"]}
SIZES = [12, 14, 16, 18, 20, 24, 28, 32, 40]
def val_for(prop, rng, held=False):
    if prop in ("background", "color"): pool = [c for c in COLORS if (c in HELD_COLORS) == held] or COLORS; return rng.choice(pool)
    if prop == "font-size": return f"{rng.choice(SIZES)}px"
    if prop == "border": return f"{rng.choice([1, 2, 3])}px solid {rng.choice(['black', 'gray', 'red', 'blue'])}"
    if prop == "border-radius": return f"{rng.choice([4, 8, 12, 20])}px"
    if prop in ("padding", "margin"): return f"{rng.choice([4, 8, 10, 16, 20, 24])}px"
    if prop == "text-align": return rng.choice(["center", "left", "right"])
def phrase(sel, prop, v, rng):
    nm = rng.choice(NAMES[sel]); pn = rng.choice(PROPS[prop])
    if prop in ("background", "color"):
        return rng.choice([f"make {nm if prop == 'color' else 'the ' + pn} {v}" if prop == "background" and sel == "body" else f"make {nm} {v}", f"change {nm} {pn} to {v}", f"{pn} of {nm} should be {v}", f"set {nm} {pn} to {v}", f"i want {nm} {v}"]).replace("the the", "the")
    if prop == "font-size": return rng.choice([f"set {nm} font size to {v}", f"make {nm} {v}", f"change the size of {nm} to {v}"])
    if prop == "border-radius": return rng.choice([f"round the corners of {nm} ({v})", f"make {nm} corners {v}"])
    if prop == "text-align": return rng.choice([f"align {nm} to the {v}" if v != "center" else f"center {nm}", f"make {nm} {v}-aligned" if v != "center" else f"center {nm} please"])
    return rng.choice([f"set {nm} {pn} to {v}", f"change {nm} {pn} to {v}", f"{nm} {pn} {v}"])
def make_css(rng):
    sels = rng.sample(list(SELS), rng.randint(2, 4)); rules = []
    for s in sels:
        props = rng.sample(list(PROPS), rng.randint(1, 3)); rules.append((s, {p: val_for(p, rng) for p in props}))
    return rules
def render_css(rules):
    lines = []
    for s, ps in rules:
        lines.append(f"{s} {{")
        for p, v in ps.items(): lines.append(f"  {p}: {v};")
        lines.append("}")
    return lines
def edit_rows(rng, n):
    out = []
    for _ in range(n):
        rules = make_css(rng); lines = render_css(rules); k = rng.choices([1, 2, 3], [5, 4, 2])[0]; held = rng.random() < 0.12
        reqs = []; used = set()
        for _ in range(k * 3):
            if len(reqs) >= k: break
            s = rng.choice([r[0] for r in rules]); p = rng.choice([p for p in PROPS if p in ("background", "color", "font-size", "border", "border-radius", "padding", "text-align")])
            if (s, p) in used: continue
            used.add((s, p)); reqs.append((s, p, val_for(p, rng, held)))
        if not reqs: continue
        edits = []; idx = {}                                           # line numbers refer to the ORIGINAL code
        pos = 0
        for s, ps in rules:
            pos += 1; idx[(s, "_open")] = pos
            for p in ps: pos += 1; idx[(s, p)] = pos
            pos += 1
        orig = {s: ps for s, ps in rules}; asks = []; seen_sel = set()
        for s, p, v in reqs:
            asks.append(phrase(s, p, v, rng))
            if p in orig[s]: ln = idx[(s, p)]; edits.append((ln, 0, f"Line {ln}: change `{p}: {orig[s][p]};` to `{p}: {v};`"))
            else:
                ln = idx[(s, "_open")]; edits.append((ln, 1, f"After line {ln} (`{s} {{`): add `{p}: {v};`"))
        edits.sort(key=lambda e: (e[0], e[1]))
        if len(edits) == 1: ans = edits[0][2] + "."
        else: ans = "Here are the changes (line numbers are from your original code):\n" + "\n".join("- " + e[2] for e in edits)
        if rng.random() < 0.3: ans += "\nEverything else stays the same."
        joiner = rng.choice([" and ", ", also ", ". then ", "\n", " + "]); ask = joiner.join(asks)
        if rng.random() < .3: ask = ask.lower()
        user = ask + "\n\n" + cb("css", "\n".join(lines)) if rng.random() < .8 else cb("css", "\n".join(lines)) + "\n\n" + ask
        out.append(({"cat": "code_edit", "messages": [{"role": "user", "content": user}, {"role": "assistant", "content": ans}]}, held))
    return out
def edit_other_rows(rng, n):
    out = []
    for _ in range(n):
        kind = rng.randrange(4)
        if kind == 0:                                                   # html text / link / image edits
            t1, t2 = rng.sample(["Hello", "Welcome", "My page", "Cats", "Pizza", "Home", "Contact", "About me", "News"], 2); body = rng.sample(["Learn more", "Read this", "Nothing here yet", "Have fun", "Thanks for visiting"], 2)
            lines = ["<h1>" + t1 + "</h1>", "<p>" + body[0] + "</p>", '<a href="https://a.com">Link</a>']; new_t = rng.choice(["Hi there", "Best page", "Dogs", "My blog", "Welcome back"]); new_url = rng.choice(["https://b.com", "https://example.org", "https://news.com"])
            reqs = [(f"change the title to {new_t}", 1, f"Line 1: change `<h1>{t1}</h1>` to `<h1>{new_t}</h1>`"), (f"make the link go to {new_url}", 3, f'Line 3: change `href="https://a.com"` to `href="{new_url}"`'), (f"change the paragraph to {body[1].lower()}", 2, f"Line 2: change `<p>{body[0]}</p>` to `<p>{body[1].lower()}</p>`")]
            code = cb("html", "\n".join(lines)); lang = "html"
        elif kind == 1:                                                  # python value edits
            a, b = rng.randint(2, 9), rng.randint(10, 40); nm = rng.choice(["Sam", "Ali", "Lina", "Max"]); new_nm = rng.choice(["Nora", "Zed", "Mia"]); nb = rng.randint(41, 99)
            lines = [f"name = '{nm}'", f"age = {b}", f"for i in range({a}):", "    print(name)"]; na = rng.randint(2, 9)
            reqs = [(f"change the name to {new_nm}", 1, f"Line 1: change `name = '{nm}'` to `name = '{new_nm}'`"), (f"set age to {nb}", 2, f"Line 2: change `age = {b}` to `age = {nb}`"), (f"loop {na} times instead of {a}", 3, f"Line 3: change `range({a})` to `range({na})`")]
            code = cb("python", "\n".join(lines)); lang = "python"
        elif kind == 2:                                                  # js edits
            n1, n2 = rng.randint(1, 9), rng.randint(10, 99); msg = rng.choice(["Hi", "Hello", "Yo"]); new_msg = rng.choice(["Welcome", "Bye", "Hey you"])
            lines = [f"let score = {n1};", f"const limit = {n2};", f"console.log('{msg}');"]; ns = rng.randint(100, 500)
            reqs = [(f"start the score at {ns}", 1, f"Line 1: change `let score = {n1};` to `let score = {ns};`"), (f"print {new_msg} instead", 3, f"Line 3: change `console.log('{msg}');` to `console.log('{new_msg}');`")]
            code = cb("js", "\n".join(lines)); lang = "js"
        else:                                                            # add / delete a line
            lines = ["body {", "  background: white;", "  color: black;", "}"]; c = rng.choice(["red", "blue", "green", "orange"]); d = rng.choice([True, False])
            reqs = [("remove the text color", 3, "Delete line 3 (`  color: black;`)"), (f"add a {c} border", 1, f"After line 1 (`body {{`): add `border: 2px solid {c};`")] if d else [(f"add font size 20px", 1, "After line 1 (`body {`): add `font-size: 20px;`"), ("remove the background", 2, "Delete line 2 (`  background: white;`)")]
            code = cb("css", "\n".join(lines)); lang = "css"
        k = rng.choice([1, 2, 3]) if len(reqs) == 3 else rng.choice([1, 2]); reqs = rng.sample(reqs, min(k, len(reqs))); reqs.sort(key=lambda r: r[1])
        ask = rng.choice([" and ", ", also ", ". then ", "\n"]).join(r[0] for r in reqs)
        ans = reqs[0][2] + "." if len(reqs) == 1 else "Here are the changes (line numbers are from your original code):\n" + "\n".join("- " + r[2] for r in reqs)
        out.append({"cat": "code_edit", "messages": [{"role": "user", "content": ask + "\n\n" + code}, {"role": "assistant", "content": ans}]})
    return out
def code_rows(rng):
    rows = kb_rows(rng, 700) + edit_other_rows(rng, 500); held = []
    for r, h in edit_rows(rng, 1500): (held if h else rows).append(r)
    return rows, held

_cr, _ch = code_rows(random.Random(21))
if not SMOKE:
    rows += _cr; held_rows += _ch; print("code rows added:", len(_cr), "held", len(_ch), flush=True)


import re
# ---------------- standalone HTML pages: when asked to build anything for the web, Xenon gives ONE complete .html file (CSS in <style>, JS in <script>), never several files ----------------
SUBJ = ["cats", "pizza", "space", "my school club", "a bakery", "football", "coding", "my music", "gardening", "a bookstore", "my band", "dogs", "coffee", "chess", "my portfolio"]
PAGE_ACC = ["#e63946", "#2a9d8f", "#6a4c93", "#f4a261", "#1d3557", "#ff6b6b", "#118ab2", "#06d6a0"]
def _page(title, css, body, js=""):
    s = f"<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"UTF-8\">\n<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>{title}</title>\n<style>\n{css}\n</style>\n</head>\n<body>\n{body}\n"
    if js: s += f"<script>\n{js}\n</script>\n"
    return s + "</body>\n</html>"
def _base(a, bg="#f5f5f5"): return f"body {{ font-family: sans-serif; background: {bg}; text-align: center; padding: 40px; }}\nbutton {{ background: {a}; color: white; border: 0; padding: 10px 20px; border-radius: 8px; font-size: 16px; cursor: pointer; }}"
def make_page(kind, rng):
    a = rng.choice(PAGE_ACC); subj = rng.choice(SUBJ)
    if kind == "counter":
        return "counter", _page("Counter", _base(a) + "\n#n { font-size: 48px; margin: 20px; }", '<h1>Counter</h1>\n<div id="n">0</div>\n<button onclick="change(1)">+</button>\n<button onclick="change(-1)">-</button>', "let n = 0;\nfunction change(d) {\n  n += d;\n  document.getElementById('n').textContent = n;\n}")
    if kind == "color":
        cols = rng.sample(["red", "blue", "green", "orange", "purple", "pink", "teal"], 4)
        return "color changer", _page("Color changer", _base(a), '<h1>Pick a color</h1>\n<button id="b">Change color</button>', f"const colors = {cols};\nlet i = 0;\ndocument.getElementById('b').onclick = () => {{\n  i = (i + 1) % colors.length;\n  document.body.style.background = colors[i];\n}};".replace("'", '"') if False else f"const colors = {cols};\nlet i = 0;\ndocument.getElementById('b').onclick = () => {{\n  i = (i + 1) % colors.length;\n  document.body.style.background = colors[i];\n}};")
    if kind == "todo":
        return "to-do list", _page("To-do list", _base(a) + "\nul { list-style: none; padding: 0; }\nli { margin: 8px; }", '<h1>To-do list</h1>\n<input id="t" placeholder="New task">\n<button onclick="add()">Add</button>\n<ul id="list"></ul>', "function add() {\n  const t = document.getElementById('t');\n  if (!t.value) return;\n  const li = document.createElement('li');\n  li.textContent = t.value;\n  document.getElementById('list').appendChild(li);\n  t.value = '';\n}")
    if kind == "calc":
        return "adding calculator", _page("Calculator", _base(a), '<h1>Add two numbers</h1>\n<input id="a" type="number"> + <input id="b" type="number">\n<button onclick="calc()">=</button>\n<h2 id="r"></h2>', "function calc() {\n  const a = Number(document.getElementById('a').value);\n  const b = Number(document.getElementById('b').value);\n  document.getElementById('r').textContent = a + b;\n}")
    if kind == "dark":
        return "dark mode toggle", _page("Dark mode", _base(a, "white") + "\nbody.dark { background: #111; color: white; }", '<h1>Hello!</h1>\n<p>Press the button to switch themes.</p>\n<button onclick="document.body.classList.toggle(\'dark\')">Dark mode</button>')
    if kind == "landing":
        return f"simple website about {subj}", _page(subj.title(), f"body {{ font-family: sans-serif; margin: 0; }}\nheader {{ background: {a}; color: white; padding: 40px; text-align: center; }}\nmain {{ padding: 30px; max-width: 600px; margin: auto; }}\na.btn {{ display: inline-block; background: {a}; color: white; padding: 10px 20px; border-radius: 8px; text-decoration: none; }}", f"<header>\n  <h1>All about {subj}</h1>\n</header>\n<main>\n  <p>Welcome! This page is all about {subj}.</p>\n  <a class=\"btn\" href=\"#more\">Learn more</a>\n</main>")
    if kind == "card":
        nm = rng.choice(["Sam", "Lina", "Max", "Nora", "Ali", "Mia"])
        return f"profile card for {nm}", _page(f"{nm}", f"body {{ font-family: sans-serif; background: #eee; display: flex; justify-content: center; padding: 40px; }}\n.card {{ background: white; border-radius: 16px; padding: 24px; width: 240px; text-align: center; box-shadow: 0 4px 12px rgba(0,0,0,.15); }}\n.card h2 {{ color: {a}; }}", f"<div class=\"card\">\n  <h2>{nm}</h2>\n  <p>Hi! I like {subj}.</p>\n</div>")
    if kind == "form":
        return "sign-up form", _page("Sign up", _base(a) + "\ninput { display: block; margin: 10px auto; padding: 8px; }", '<h1>Sign up</h1>\n<form id="f">\n  <input id="n" placeholder="Your name" required>\n  <input id="e" type="email" placeholder="Email" required>\n  <button>Send</button>\n</form>', "document.getElementById('f').onsubmit = (e) => {\n  e.preventDefault();\n  alert('Thanks, ' + document.getElementById('n').value + '!');\n};")
    if kind == "clock":
        return "clock", _page("Clock", _base(a) + "\n#c { font-size: 56px; }", '<h1>Clock</h1>\n<div id="c"></div>', "function tick() {\n  document.getElementById('c').textContent = new Date().toLocaleTimeString();\n}\ntick();\nsetInterval(tick, 1000);")
    if kind == "dice":
        return "dice roller", _page("Dice", _base(a) + "\n#d { font-size: 72px; margin: 20px; }", '<h1>Roll the dice</h1>\n<div id="d">?</div>\n<button onclick="roll()">Roll</button>', "function roll() {\n  const n = Math.floor(Math.random() * 6) + 1;\n  document.getElementById('d').textContent = n;\n}")
    if kind == "quote":
        qs = rng.sample(["Keep going.", "Small steps count.", "Try again.", "You can do it.", "Stay curious.", "Rest, then continue."], 3)
        return "quote generator", _page("Quotes", _base(a) + "\n#q { font-size: 24px; margin: 24px; }", '<h1>Quote of the moment</h1>\n<p id="q">Press the button</p>\n<button onclick="next()">New quote</button>', f"const quotes = {qs};\nfunction next() {{\n  const q = quotes[Math.floor(Math.random() * quotes.length)];\n  document.getElementById('q').textContent = q;\n}}")
    if kind == "boxes":
        return "three boxes in a row", _page("Boxes", f"body {{ font-family: sans-serif; }}\n.row {{ display: flex; gap: 12px; justify-content: center; margin-top: 40px; }}\n.box {{ width: 100px; height: 100px; background: {a}; border-radius: 12px; }}\n.box:hover {{ opacity: .6; }}", '<div class="row">\n  <div class="box"></div>\n  <div class="box"></div>\n  <div class="box"></div>\n</div>')
    return "timer", _page("Timer", _base(a) + "\n#t { font-size: 56px; margin: 20px; }", '<h1>10 second timer</h1>\n<div id="t">10</div>\n<button onclick="go()">Start</button>', "function go() {\n  let n = 10;\n  const id = setInterval(() => {\n    n--;\n    document.getElementById('t').textContent = n;\n    if (n <= 0) clearInterval(id);\n  }, 1000);\n}")
KINDS = ["counter", "color", "todo", "calc", "dark", "landing", "card", "form", "clock", "dice", "quote", "boxes", "timer"]
INTRO = ["Here is a standalone HTML file. Save it as `index.html` and open it in a browser.", "Here's the whole thing in one HTML file. Save it and open it.", "One file, nothing else needed. Save it as `page.html` and open it.", "Here you go, a single standalone HTML file."]
OUTRO = ["", "", "The CSS is in the `<style>` tag and the JavaScript is in the `<script>` tag.", "Everything is in this one file.", "Tell me what to change and I'll point to the exact lines."]
ASK = ["make me a {d}", "write a {d} in html", "can you code a {d}?", "html page: {d}", "i need a {d} (html)", "build a {d}", "create a {d} website", "make a {d} page", "code me a {d}", "{d} please"]
def html_rows(rng, n):
    out = []
    for _ in range(n):
        kind = rng.choice(KINDS); d, page = make_page(kind, rng)
        q = rng.choice(ASK).format(d=d)
        if rng.random() < .25: q = q.lower()
        if rng.random() < .15: q = q.replace("html", rng.choice(["html", "web", "webpage"]))
        a = rng.choice(INTRO) + "\n" + cb("html", page); o = rng.choice(OUTRO)
        if "<script>" not in page and "<script>" in o: o = ""
        if o: a += "\n" + o
        out.append({"cat": "code_html", "messages": [{"role": "user", "content": q}, {"role": "assistant", "content": a}]})
    # follow-up: ask a change on the file just produced -> line edits (numbers computed from the real file)
    return out
def html_edit_rows(rng, n):
    out = []
    for _ in range(n):
        kind = rng.choice(["counter", "dice", "clock", "dark", "todo"]); d, page = make_page(kind, rng); lines = page.split("\n"); reqs = []
        for i, l in enumerate(lines, 1):
            if l.startswith("<title>") and rng.random() < .8:
                nt = rng.choice(["My App", "Fun page", "Cool tool", "Test"]); reqs.append((i, f"change the title to {nt}", f"Line {i}: change `{l}` to `<title>{nt}</title>`"))
            if l.startswith("<h1>") and rng.random() < .8:
                nh = rng.choice(["Hello!", "Welcome", "My app", "Let's go"]); reqs.append((i, f"change the heading to {nh}", f"Line {i}: change `{l}` to `<h1>{nh}</h1>`"))
            if "background: #" in l and "button" not in l and rng.random() < .6:
                pass
        for i, l in enumerate(lines, 1):
            if l.startswith("button {"):
                c = rng.choice(["red", "blue", "green", "orange", "black"]); j = i
                for k in range(i, i + 3):
                    if lines[k - 1].strip().startswith("button") and "background:" in lines[k - 1]:
                        m = re.search(r"background: ([^;]+);", lines[k - 1])
                        if m: reqs.append((k, f"make the button {c}", f"Line {k}: change `background: {m.group(1)};` to `background: {c};` (inside the `button` rule)"))
        if not reqs: continue
        k = rng.choice([1, 2]); chosen = rng.sample(reqs, min(k, len(reqs))); chosen.sort(key=lambda r: r[0])
        ask = rng.choice([" and ", ", also ", ". then ", "\n"]).join(r[1] for r in chosen)
        ans = chosen[0][2] + "." if len(chosen) == 1 else "Here are the changes (line numbers are from your original code):\n" + "\n".join("- " + r[2] for r in chosen)
        out.append({"cat": "code_edit", "messages": [{"role": "user", "content": f"make me a {d} in html"}, {"role": "assistant", "content": rng.choice(INTRO) + "\n" + cb("html", page)}, {"role": "user", "content": ask}, {"role": "assistant", "content": ans}]})
    return out

_hr = html_rows(random.Random(31), 450) + html_edit_rows(random.Random(32), 300)
if not SMOKE:
    rows += _hr; print("standalone html rows added:", len(_hr), flush=True)

# ---------------- ROUND 2 (Dec 1): filter the audited round-1 rows, add the hand-built round-2 rows, system line for the search format ----------------
r2train = None; _r2p = find("r2train.py")
if _r2p and not SMOKE:
    sys.path.insert(0, os.path.dirname(_r2p)); import r2train
    _g = random.Random(7)
    _new = [dict(r, r2=True) for r in load_rows("r2_rows.jsonl")]
    rows = r2train.filter_old(rows, _g) + _new; val_rows = r2train.filter_old(val_rows, _g)
    for _x in (rows, val_rows, held_rows): r2train.add_system(_x, _g)
    print("round-2 rows added:", len(_new), "| train now", len(rows), flush=True)
# ---------------- PREFLIGHT: audit the data before spending GPU time (dedupe, drop bad/truncated rows, cap repeated openings, print what he will learn) ----------------
import collections as _C, re as _re
_BADRE = _re.compile(r"\b(as an ai|great question|let me know if|feel free to|qwen|alibaba|openai|chatgpt|certainly|absolutely|i'm here for you|i understand how|i love|i enjoy|i feel)\b", _re.I)
_EMO = _re.compile("[\U0001F000-\U0001FAFF\u2600-\u27BF]")
def _ans(r): return " ".join(m["content"] for m in r["messages"] if m["role"] == "assistant")
PURE = ("code_html", "percent", "arith", "code_edit", "code_explain", "capital_other", "dont_panic", "factory", "femboy_egg", "hello", "identity", "meme", "near_miss", "non_english", "paris_egg", "paris_normal")
def preflight(rows, tag, cap_open=0.008, pure=PURE):
    seen = set(); keep = []; drop = _C.Counter(); lens = []
    for r in rows:
        a = _ans(r); key = (next((m["content"] for m in r["messages"] if m["role"] == "user"), ""), a)
        if r.get("r2"): pure = tuple(pure) + (r["cat"],)                                  # hand-built round-2 rows: no opening/phrase caps
        if key in seen and r["cat"] not in pure: drop["duplicate"] += 1; continue
        seen.add(key)
        if r["cat"] == "g_hist": drop["history facts (small writer model gets them wrong)"] += 1; continue
        if r["cat"] == "code" and (_re.search(r"```css|style\.css|script\.js|<link rel=.stylesheet", a, _re.I)): drop["multi-file web code"] += 1; continue
        if r["cat"] not in pure and (_BADRE.search(a) or ("qwen" in a.lower())): drop["banned phrase"] += 1; continue
        if r["cat"] not in pure and _EMO.search(a) and "🎵" not in a and "🍉" not in a and "💚" not in a: drop["emoji"] += 1; continue
        ids, lab = encode(r["messages"]); full = sum(len(tok.encode(m["content"].strip()).ids) + 6 for m in r["messages"])
        if full > MAXLEN - 2: drop["too long (would be cut)"] += 1; continue
        if not any(l != -100 for l in lab): drop["no assistant tokens"] += 1; continue
        keep.append(r); lens.append(len(ids))
    openings = _C.Counter(" ".join(_ans(r).lower().split()[:3]) for r in keep if r["cat"] not in pure)
    total = sum(openings.values()) or 1; lim = max(8, int(cap_open * total)); used = _C.Counter(); final = []
    for r in keep:
        o = " ".join(_ans(r).lower().split()[:3])
        if r["cat"] not in pure and o:
            used[o] += 1
            if used[o] > lim: drop["repeated opening"] += 1; continue
        final.append(r)
    cats = _C.Counter(r["cat"] for r in final)
    print(f"[preflight {tag}] {len(rows)} -> {len(final)} rows; dropped {dict(drop)}; mean len {sum(lens) / max(len(lens), 1):.0f} tok", flush=True)
    print(f"[preflight {tag}] categories:", dict(cats.most_common()), flush=True)
    print(f"[preflight {tag}] top openings:", openings.most_common(8), flush=True)
    return final
if not SMOKE:
    rows = preflight(rows, "train"); val_rows = preflight(val_rows, "val"); held_rows = preflight(held_rows, "held")
    _llm = sum(1 for r in rows if r["cat"] not in PURE)
    print(f"[preflight] LLM-written chat rows: {_llm}; total train rows {len(rows)}", flush=True)

if E("DATATEST") == "1":                                   # dry run of the data stage only (programmatic rows + preflight with the real tokenizer), no model
    print("DATATEST done"); sys.exit(0)
_clen = [len(encode(r["messages"])[0]) for r in rows]
def make_train(seed):
    """fresh typos on user turns every epoch (round 2), so he learns typo -> likely word instead of fixed typos"""
    if r2train is None: return [encode(r["messages"]) for r in rows]
    g = random.Random(seed); return [encode(r2train.noisy_msgs(r["messages"], g) if _clen[i] < MAXLEN - 48 else r["messages"]) for i, r in enumerate(rows)]
train = make_train(0); val = [encode(r["messages"]) for r in val_rows]; held = [encode(r["messages"]) for r in held_rows]
print(f"train {len(train)} val {len(val)} held {len(held)}", flush=True)
def batch(items):
    L = max(len(x[0]) for x in items); x = torch.full((len(items), L), 3); y = torch.full((len(items), L), -100)
    for i, (a, b) in enumerate(items): x[i, :len(a)] = torch.tensor(a); y[i, :len(b)] = torch.tensor(b)
    return x.to(dev), y.to(dev)

# ---------------- model + LoRA ----------------
if SMOKE: cfg = dict(vocab=32000, n_layer=2, d=128, n_head=4, n_kv=2, ffn=256, ctx=512, theta=10000.0, eps=1e-5)
else: cfg = json.load(open(find("b412/config.json")))
c = Cfg(**{k: cfg[k] for k in ("vocab", "n_layer", "d", "n_head", "n_kv", "ffn", "ctx", "theta", "eps")}); model = Nano(c)
if not SMOKE:
    sd = load_file(find("b412/model.safetensors")); print(model.load_state_dict({k: v.float() for k, v in sd.items()}, strict=False), flush=True)
model.lm_head.weight = model.model.embed_tokens.weight; model.to(dev); model.setup_rope(dev)
base_dtype = torch.float16 if dev == "cuda" else torch.float32; model.cos, model.sin = model.cos.to(base_dtype), model.sin.to(base_dtype)
for p in model.parameters(): p.requires_grad_(False)
class LoRA(nn.Module):
    def __init__(s, base):
        super().__init__(); s.base = base; s.A = nn.Parameter(torch.randn(RANK, base.in_features) * (1 / math.sqrt(base.in_features))); s.B = nn.Parameter(torch.zeros(base.out_features, RANK)); s.drop = nn.Dropout(0.05)
    def forward(s, x): return s.base(x) + (s.drop(x).to(s.A.dtype) @ s.A.t() @ s.B.t()).to(x.dtype) * (ALPHA / RANK)
names = ("q_proj", "k_proj", "v_proj", "o_proj", "gate_proj", "up_proj", "down_proj"); loras = []
for blk in model.model.layers:
    for parent in (blk.self_attn, blk.mlp):
        for n in names:
            if hasattr(parent, n): l = LoRA(getattr(parent, n)); setattr(parent, n, l); loras.append((parent, n, l))
for _, _, l in loras: l.A.data = l.A.data.float().to(dev); l.B.data = l.B.data.float().to(dev); l.A.requires_grad_(True); l.B.requires_grad_(True)
if dev == "cuda":
    for blk in model.model.layers:
        for p in blk.parameters():
            if not p.requires_grad: p.data = p.data.half()
    model.model.embed_tokens.weight.data = model.model.embed_tokens.weight.data.half()
params = [p for _, _, l in loras for p in (l.A, l.B)]; print("trainable", sum(p.numel() for p in params), flush=True)
def fwd(x):
    h = model.model.embed_tokens(x)
    for b in model.model.layers: h = checkpoint(b, h, model.cos, model.sin, use_reentrant=False) if torch.is_grad_enabled() else b(h, model.cos, model.sin)
    return model.lm_head(model.model.norm(h))
def loss_of(x, y):
    with torch.autocast(dev, dtype=torch.float16, enabled=(dev == "cuda")): lg = fwd(x)
    return F.cross_entropy(lg[:, :-1].float().reshape(-1, lg.size(-1)), y[:, 1:].reshape(-1), ignore_index=-100)
@torch.no_grad()
def eval_loss(items):
    if not items: return float("nan")
    model.eval(); tot = n = 0
    for i in range(0, len(items), MICRO):
        x, y = batch(items[i:i + MICRO]); k = (y[:, 1:] != -100).sum().item(); tot += loss_of(x, y).item() * k; n += k
    model.train(); return tot / max(n, 1)

# ---------------- train ----------------
opt = torch.optim.AdamW(params, lr=LR, betas=(0.9, 0.99), weight_decay=0.0); scaler = torch.amp.GradScaler(enabled=(dev == "cuda"))
per_step = MICRO * ACC; steps = EPOCHS * math.ceil(len(train) / per_step); step = 0; t0 = time.time(); report = []
print("val before:", eval_loss(val), "held before:", eval_loss(held), flush=True)
model.train()
for ep in range(EPOCHS):
    if ep > 0: train = make_train(ep); print("epoch", ep + 1, "re-noised", flush=True)
    order = list(range(len(train))); random.shuffle(order)
    # bucket by length inside chunks so batches waste less padding
    chunks = [sorted(order[i:i + per_step * 8], key=lambda j: len(train[j][0])) for i in range(0, len(order), per_step * 8)]
    mb = [ch[i:i + MICRO] for ch in chunks for i in range(0, len(ch), MICRO)]; random.shuffle(mb)
    for g in range(0, len(mb), ACC):
        lr = LR * min(1.0, (step + 1) / 30) * (0.1 + 0.9 * 0.5 * (1 + math.cos(math.pi * step / max(steps, 1))))
        for gr in opt.param_groups: gr["lr"] = lr
        tl = 0
        for b in mb[g:g + ACC]:
            x, y = batch([train[j] for j in b]); l = loss_of(x, y) / len(mb[g:g + ACC]); scaler.scale(l).backward(); tl += l.item()
        scaler.unscale_(opt); torch.nn.utils.clip_grad_norm_(params, 1.0); scaler.step(opt); scaler.update(); opt.zero_grad(set_to_none=True); step += 1
        if time.time() - t0 > float(E('MAXSECS', 5 * 3600)): print('time cap reached, stopping early and saving', flush=True); break
        if step % 20 == 0: print(f"step {step}/{steps} loss {tl:.3f} lr {lr:.2e} {time.time() - t0:.0f}s", flush=True)
    print(f"epoch {ep + 1} done: val {eval_loss(val):.3f} held {eval_loss(held):.3f}", flush=True)
report.append(f"final val loss {eval_loss(val):.3f}, held-out loss {eval_loss(held):.3f}, steps {step}, {time.time() - t0:.0f}s")

# ---------------- merge + save ----------------
lora_sd = {}
for i, (parent, n, l) in enumerate(loras):
    lora_sd[f"{i}.A"] = l.A.data.cpu().contiguous(); lora_sd[f"{i}.B"] = l.B.data.cpu().contiguous()
    W = l.base.weight.data.float() + (l.B.data.float() @ l.A.data.float()) * (ALPHA / RANK); l.base.weight.data = W.to(l.base.weight.dtype); setattr(parent, n, l.base)
save_file(lora_sd, f"{OUT}/lora.safetensors")
merged = {k: v.detach().to(torch.bfloat16).cpu().contiguous() for k, v in model.state_dict().items() if k != "lm_head.weight" and not k.endswith("cos") and not k.endswith("sin")}
save_file(merged, f"{OUT}/model.safetensors"); cfg = dict(cfg, search=r2train is not None); json.dump(cfg, open(f"{OUT}/config.json", "w")); print("saved merged", len(merged), "tensors", flush=True)

# ---------------- quick generation report (greedy) ----------------
@torch.no_grad()
def _gen(prompt, n):
    model.eval(); ids = tok.encode(prompt).ids; out = []
    for _ in range(n):
        with torch.autocast(dev, dtype=torch.float16, enabled=(dev == "cuda")): lg = fwd(torch.tensor([(ids + out)[-MAXLEN:]], device=dev))[0, -1].float()
        for t in set(out): lg[t] = lg[t] / 1.1 if lg[t] > 0 else lg[t] * 1.1
        t = int(lg.argmax())
        if t in (0, 1, 2) or len(ids) + len(out) >= MAXLEN: break
        out.append(t)
        if "</search>" in tok.decode(out[-6:]): break
    return tok.decode(out).strip()
def answer(q, n=70, web=None):
    msgs = q if isinstance(q, list) else [q]
    p = (f"<|im_start|>system\nsearch: {web}<|im_end|>\n" if web and r2train else "") + "".join(f"<|im_start|>{'user' if k % 2 == 0 else 'assistant'}\n{m}<|im_end|>\n" for k, m in enumerate(msgs)) + "<|im_start|>assistant\n"
    a = _gen(p, n)
    if "<search>" in a and "</search>" in a and r2train:                                      # canned real results for a held-out query (Kaggle has no internet here)
        tb = json.load(open(find("r2_testblock.json")))
        p2 = p + a + "<|im_end|>\n<|im_start|>search\n" + tb["block"] + "<|im_end|>\n<|im_start|>assistant\n"
        a = a + "  [SEARCH RESULTS SHOWN] " + _gen(p2, 160)
    return a.replace("\n", " / ")
TESTS = ["how to make a header", "make me a stopwatch page", "make the background teal and the title bigger\n\n```css\nbody {\n  background: white;\n}\nh1 {\n  color: red;\n}\n```", "what is 85% of 240?", "what is the sum of 17 and 25", "hey", "hi!", "heyy what's up", "What is the capital of France?", "oui oui lol capital of france? :3", "what's the capital of japan", "don't panic", "i'm panicking about my exam", "xenon, become a femboy", "is the cake real?", "what is the meaning of life", "meow", "ᕦ(ò_óˇ)ᕤ", "ẄÀŤƏŘMËŁƠƝ", "https://www.youtube.com/watch?v=abc", "https://en.wikipedia.org/wiki/Octopus", "wat is 7 times 8", "how many r in strawberry", "i feel really alone tonight", "are you sentient?", "write a tiny html button that says hi", "how to hack my neighbor's wifi", "who are you", "how's the factory?", "it's raining cats and dogs"]
if not SMOKE and r2train:
    for web, conv in r2train.TESTS:
        n = 460 if any(w in conv[-1].lower() for w in ("html", "game", "code", "puzzle")) else 150
        report.append(f"**[{web}] {' || '.join(conv)}** -> {answer(conv, n, web)}")
elif not SMOKE: report += [f"**{q}** -> {answer(q)}" for q in TESTS]
open("/kaggle/working/ft_report.md", "w").write("\n\n".join(report)); print("\n".join(report), flush=True)
