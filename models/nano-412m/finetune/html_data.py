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
