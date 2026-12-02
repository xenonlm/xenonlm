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
