"""Small standalone HTML games (one file, CSS in <style>, JS in <script>), each under ~350 tokens so they fit the 512 window.
game(rng) -> (name, page). Variants: accent color, background, title wording, numbers. HELD games are test-only."""
import random
ACC = ["tomato", "teal", "royalblue", "purple", "orange", "seagreen", "crimson", "steelblue", "hotpink", "indigo"]
BG = ["whitesmoke", "ivory", "aliceblue", "honeydew", "lavender", "#222", "#333"]
def page(title, css, body, js, rng):
    """compact valid HTML5 (html/head/body tags are optional in HTML5); keeps UTF-8 + the phone viewport line"""
    a = rng.choice(ACC); bg = rng.choice(BG); dark = bg in ("#222", "#333")
    if js.count("document.getElementById(") >= 3: js = "const $ = id => document.getElementById(id);\n" + js.replace("document.getElementById(", "$(")
    base = f"body {{ font-family: sans-serif; background: {bg};{' color: white;' if dark else ''} text-align: center; }}\nbutton {{ background: {a}; color: white; border: 0; padding: 10px; border-radius: 8px; }}"
    return f"""<!DOCTYPE html>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{title}</title>
<style>
{base}{chr(10) + css if css else ""}
</style>
{body}
<script>
{js}
</script>"""
def T(rng, *names): return rng.choice(names)
def guess(rng):
    n = rng.choice([10, 20, 50, 100]); t = T(rng, "Guess the Number", "Number Guess", "Guess It")
    return "guess the number", page(t, "input { font-size: 18px; width: 80px; padding: 6px; }", f'<h1>{t}</h1>\n<p>I picked a number from 1 to {n}.</p>\n<input id="g" type="number">\n<button onclick="check()">Guess</button>\n<p id="msg"></p>',
        f"let secret = Math.floor(Math.random() * {n}) + 1;\nlet tries = 0;\nfunction check() {{\n  const g = Number(document.getElementById('g').value);\n  tries++;\n  let m = g < secret ? 'Too low!' : g > secret ? 'Too high!' : 'Got it in ' + tries + ' tries!';\n  document.getElementById('msg').textContent = m;\n}}", rng)
def rps(rng):
    t = T(rng, "Rock Paper Scissors", "RPS", "Rock, Paper, Scissors")
    return "rock paper scissors", page(t, "#res { font-size: 22px; margin: 16px; }", f'<h1>{t}</h1>\n<button onclick="play(\'rock\')">Rock</button>\n<button onclick="play(\'paper\')">Paper</button>\n<button onclick="play(\'scissors\')">Scissors</button>\n<p id="res"></p>\n<p>Score: <span id="s">0</span></p>',
        "const opts = ['rock', 'paper', 'scissors'];\nlet score = 0;\nfunction play(me) {\n  const cpu = opts[Math.floor(Math.random() * 3)];\n  let r = 'Draw!';\n  if ((me === 'rock' && cpu === 'scissors') || (me === 'paper' && cpu === 'rock') || (me === 'scissors' && cpu === 'paper')) { r = 'You win!'; score++; }\n  else if (me !== cpu) { r = 'You lose!'; score--; }\n  document.getElementById('res').textContent = 'Computer chose ' + cpu + '. ' + r;\n  document.getElementById('s').textContent = score;\n}", rng)
def reaction(rng):
    t = T(rng, "Reaction Time", "How Fast Are You?", "Reaction Test")
    return "reaction time test", page(t, "#box { width: 220px; height: 140px; margin: 20px auto; border-radius: 12px; background: #888; }", f'<h1>{t}</h1>\n<div id="box" onclick="hit()"></div>\n<button onclick="start()">Start</button>\n<p id="msg">Click start, then click the box when it turns green.</p>',
        "let t0 = 0, waiting = false;\nfunction start() {\n  const box = document.getElementById('box');\n  box.style.background = '#888'; waiting = true;\n  document.getElementById('msg').textContent = 'Wait for green...';\n  setTimeout(() => { box.style.background = 'green'; t0 = Date.now(); }, 1000 + Math.random() * 3000);\n}\nfunction hit() {\n  if (!waiting || !t0) return;\n  document.getElementById('msg').textContent = 'Your time: ' + (Date.now() - t0) + ' ms';\n  waiting = false; t0 = 0;\n}", rng)
def clickrace(rng):
    s = rng.choice([5, 10]); t = T(rng, "Click Race", "Click Speed Test", "Fast Fingers")
    return "click speed game", page(t, "#n { font-size: 48px; margin: 10px; }", f'<h1>{t}</h1>\n<p>How many clicks in {s} seconds?</p>\n<div id="n">0</div>\n<button id="b" onclick="tap()">Click me!</button>\n<p id="msg"></p>',
        f"let n = 0, on = false, done = false;\nfunction tap() {{\n  if (done) return;\n  if (!on) {{ on = true; setTimeout(end, {s * 1000}); }}\n  n++;\n  document.getElementById('n').textContent = n;\n}}\nfunction end() {{\n  done = true;\n  document.getElementById('msg').textContent = 'Time! ' + n + ' clicks.';\n}}", rng)
def coin(rng):
    t = T(rng, "Coin Flip", "Heads or Tails", "Flip a Coin")
    return "coin flip game", page(t, "#c { font-size: 40px; margin: 16px; }", f'<h1>{t}</h1>\n<p>Guess the flip!</p>\n<button onclick="flip(\'Heads\')">Heads</button>\n<button onclick="flip(\'Tails\')">Tails</button>\n<div id="c"></div>\n<p>Streak: <span id="s">0</span></p>',
        "let streak = 0;\nfunction flip(guess) {\n  const r = Math.random() < 0.5 ? 'Heads' : 'Tails';\n  streak = r === guess ? streak + 1 : 0;\n  document.getElementById('c').textContent = r + (r === guess ? ' - right!' : ' - wrong!');\n  document.getElementById('s').textContent = streak;\n}", rng)
def higher(rng):
    t = T(rng, "Higher or Lower", "Higher Lower", "Hi-Lo")
    return "higher or lower game", page(t, "#num { font-size: 56px; margin: 12px; }", f'<h1>{t}</h1>\n<div id="num"></div>\n<button onclick="guess(1)">Higher</button>\n<button onclick="guess(-1)">Lower</button>\n<p id="msg"></p>\n<p>Score: <span id="s">0</span></p>',
        "let cur = roll(), score = 0;\nfunction roll() { return Math.floor(Math.random() * 100) + 1; }\ndocument.getElementById('num').textContent = cur;\nfunction guess(dir) {\n  const next = roll();\n  const ok = dir > 0 ? next >= cur : next <= cur;\n  score = ok ? score + 1 : 0;\n  document.getElementById('msg').textContent = 'Next was ' + next + (ok ? '. Nice!' : '. Missed!');\n  cur = next;\n  document.getElementById('num').textContent = cur;\n  document.getElementById('s').textContent = score;\n}", rng)
def mole(rng):
    t = T(rng, "Whack-a-Mole", "Whack the Mole", "Mole Hunt")
    return "whack-a-mole", page(t, "#grid { display: grid; grid-template-columns: repeat(3, 70px); gap: 8px; justify-content: center; }\n#grid button { height: 70px; font-size: 28px; }", f'<h1>{t}</h1>\n<div id="grid"></div>\n<p>Score: <span id="s">0</span></p>',
        "let score = 0, mole = 0;\nconst grid = document.getElementById('grid');\nfor (let i = 0; i < 9; i++) {\n  const b = document.createElement('button');\n  b.onclick = () => { if (i === mole) { score++; document.getElementById('s').textContent = score; move(); } };\n  grid.appendChild(b);\n}\nfunction move() {\n  mole = Math.floor(Math.random() * 9);\n  [...grid.children].forEach((b, i) => b.textContent = i === mole ? '🐹' : '');\n}\nmove();\nsetInterval(move, 900);", rng)
def typing(rng):
    t = T(rng, "Typing Test", "Type Fast", "Speed Typing")
    return "typing speed game", page(t, "#w { font-size: 30px; margin: 14px; }\ninput { font-size: 20px; padding: 6px; }", f'<h1>{t}</h1>\n<div id="w"></div>\n<input id="in" oninput="check()" placeholder="type here">\n<p>Score: <span id="s">0</span></p>',
        "const words = ['apple', 'river', 'planet', 'music', 'tiger', 'pencil', 'rocket', 'garden'];\nlet word = '', score = 0;\nfunction next() { word = words[Math.floor(Math.random() * words.length)]; document.getElementById('w').textContent = word; }\nfunction check() {\n  const box = document.getElementById('in');\n  if (box.value.trim() === word) { score++; box.value = ''; document.getElementById('s').textContent = score; next(); }\n}\nnext();", rng)
def ttt(rng):
    t = T(rng, "Tic Tac Toe", "Tic-Tac-Toe", "X and O")
    return "tic tac toe", page(t, "#b { display: grid; grid-template-columns: repeat(3, 70px); gap: 6px; justify-content: center; }\n#b button { height: 70px; font-size: 30px; }", f'<h1>{t}</h1>\n<div id="b"></div>\n<p id="msg">X goes first.</p>',
        "let turn = 'X', cells = Array(9).fill('');\nconst wins = [[0,1,2],[3,4,5],[6,7,8],[0,3,6],[1,4,7],[2,5,8],[0,4,8],[2,4,6]];\nconst b = document.getElementById('b');\nfor (let i = 0; i < 9; i++) {\n  const c = document.createElement('button');\n  c.onclick = () => {\n    if (cells[i]) return;\n    cells[i] = turn; c.textContent = turn;\n    if (wins.some(w => w.every(k => cells[k] === turn))) document.getElementById('msg').textContent = turn + ' wins!';\n    turn = turn === 'X' ? 'O' : 'X';\n  };\n  b.appendChild(c);\n}", rng)
def digits(rng):
    n = rng.choice([4, 5, 6]); t = T(rng, "Memory Digits", "Remember the Number", "Memory Test")
    return "memory game", page(t, "#d { font-size: 40px; margin: 14px; letter-spacing: 4px; }\ninput { font-size: 20px; padding: 6px; }", f'<h1>{t}</h1>\n<div id="d"></div>\n<button onclick="show()">Show</button>\n<input id="in" placeholder="type it back">\n<button onclick="check()">Check</button>\n<p id="msg"></p>',
        f"let num = '';\nfunction show() {{\n  num = String(Math.floor(Math.random() * 9 * 10 ** {n - 1}) + 10 ** {n - 1});\n  const d = document.getElementById('d');\n  d.textContent = num;\n  setTimeout(() => d.textContent = '?'.repeat({n}), 2000);\n}}\nfunction check() {{\n  const ok = document.getElementById('in').value === num;\n  document.getElementById('msg').textContent = ok ? 'Correct!' : 'Nope, it was ' + num;\n}}", rng)
def dice(rng):
    t = T(rng, "Dice Duel", "Roll Off", "Dice Battle")
    return "dice game", page(t, ".d { font-size: 50px; margin: 10px; }", f'<h1>{t}</h1>\n<p>You: <span class="d" id="me">-</span> Computer: <span class="d" id="cpu">-</span></p>\n<button onclick="roll()">Roll</button>\n<p id="msg"></p>',
        "function roll() {\n  const me = Math.ceil(Math.random() * 6), cpu = Math.ceil(Math.random() * 6);\n  document.getElementById('me').textContent = me;\n  document.getElementById('cpu').textContent = cpu;\n  document.getElementById('msg').textContent = me > cpu ? 'You win!' : me < cpu ? 'Computer wins!' : 'Tie!';\n}", rng)
def mathquiz(rng):
    m = rng.choice([10, 20, 50]); t = T(rng, "Math Quiz", "Quick Maths", "Sum Sprint")
    return "math quiz game", page(t, "#q { font-size: 32px; margin: 12px; }\ninput { font-size: 20px; width: 90px; padding: 6px; }", f'<h1>{t}</h1>\n<div id="q"></div>\n<input id="a" type="number">\n<button onclick="check()">Answer</button>\n<p>Score: <span id="s">0</span></p>',
        f"let x, y, score = 0;\nfunction next() {{\n  x = Math.ceil(Math.random() * {m}); y = Math.ceil(Math.random() * {m});\n  document.getElementById('q').textContent = x + ' + ' + y + ' = ?';\n}}\nfunction check() {{\n  const a = document.getElementById('a');\n  if (Number(a.value) === x + y) {{ score++; document.getElementById('s').textContent = score; }}\n  a.value = ''; next();\n}}\nnext();", rng)
def catchbtn(rng):
    t = T(rng, "Catch the Button", "Catch Me", "Runaway Button")
    return "catch the button game", page(t, "#b { position: absolute; }", f'<h1>{t}</h1>\n<p>Catches: <span id="s">0</span></p>\n<button id="b" onclick="caught()">Catch me</button>',
        "let score = 0;\nconst b = document.getElementById('b');\nfunction move() {\n  b.style.left = Math.random() * (innerWidth - 120) + 'px';\n  b.style.top = 120 + Math.random() * (innerHeight - 200) + 'px';\n}\nfunction caught() { score++; document.getElementById('s').textContent = score; move(); }\nmove();\nsetInterval(move, 1200);", rng)
def colorpick(rng):
    t = T(rng, "Color Match", "Click the Color", "Color Quiz")
    return "color matching game", page(t, ".c { width: 70px; height: 70px; display: inline-block; margin: 6px; border-radius: 10px; cursor: pointer; }", f'<h1>{t}</h1>\n<p>Click the <b id="name"></b> box!</p>\n<div id="row"></div>\n<p>Score: <span id="s">0</span></p>',
        "const cols = ['red', 'blue', 'green', 'orange', 'purple'];\nlet target, score = 0;\nfunction round() {\n  target = cols[Math.floor(Math.random() * cols.length)];\n  document.getElementById('name').textContent = target;\n  const row = document.getElementById('row'); row.innerHTML = '';\n  for (const c of cols) {\n    const d = document.createElement('div'); d.className = 'c'; d.style.background = c;\n    d.onclick = () => { if (c === target) { score++; document.getElementById('s').textContent = score; } round(); };\n    row.appendChild(d);\n  }\n}\nround();", rng)
def oddemoji(rng):
    pairs = rng.choice([("🍎", "🍏"), ("😀", "😃"), ("🐱", "🐯"), ("⭐", "🌟")]); t = T(rng, "Odd One Out", "Spot the Odd One", "Find It")
    return "odd one out game", page(t, "#g button { font-size: 28px; width: 56px; height: 56px; background: transparent; }", f'<h1>{t}</h1>\n<p>Find the different one!</p>\n<div id="g"></div>\n<p>Score: <span id="s">0</span></p>',
        f"let score = 0;\nfunction round() {{\n  const g = document.getElementById('g'); g.innerHTML = '';\n  const odd = Math.floor(Math.random() * 16);\n  for (let i = 0; i < 16; i++) {{\n    const b = document.createElement('button');\n    b.textContent = i === odd ? '{pairs[1]}' : '{pairs[0]}';\n    b.onclick = () => {{ if (i === odd) {{ score++; document.getElementById('s').textContent = score; }} round(); }};\n    g.appendChild(b);\n    if (i % 4 === 3) g.appendChild(document.createElement('br'));\n  }}\n}}\nround();", rng)
def hangman(rng):
    t = T(rng, "Guess the Word", "Word Guess", "Letter Hunt")
    return "word guessing game", page(t, "#w { font-size: 34px; letter-spacing: 6px; margin: 14px; }\ninput { font-size: 20px; width: 50px; padding: 6px; }", f'<h1>{t}</h1>\n<div id="w"></div>\n<input id="l" maxlength="1">\n<button onclick="guess()">Guess</button>\n<p>Lives: <span id="lives">6</span></p>\n<p id="msg"></p>',
        "const words = ['banana', 'castle', 'dragon', 'pirate', 'jungle'];\nconst word = words[Math.floor(Math.random() * words.length)];\nlet found = [], lives = 6;\nfunction show() { document.getElementById('w').textContent = [...word].map(c => found.includes(c) ? c : '_').join(''); }\nfunction guess() {\n  const box = document.getElementById('l'), c = box.value.toLowerCase(); box.value = '';\n  if (word.includes(c)) found.push(c); else lives--;\n  document.getElementById('lives').textContent = lives;\n  show();\n  if (![...word].some(x => !found.includes(x))) document.getElementById('msg').textContent = 'You got it!';\n  if (lives <= 0) document.getElementById('msg').textContent = 'Out of lives! It was ' + word;\n}\nshow();", rng)
def stopat(rng):
    g = rng.choice([3, 5, 7]); t = T(rng, "Stop the Clock", f"Stop at {g}", "Perfect Timing")
    return "timing game", page(t, "#t { font-size: 52px; margin: 12px; }", f'<h1>{t}</h1>\n<p>Stop the timer at exactly {g}.00 seconds!</p>\n<div id="t">0.00</div>\n<button onclick="go()">Start / Stop</button>\n<p id="msg"></p>',
        f"let t0 = 0, timer = null;\nfunction go() {{\n  if (!timer) {{\n    t0 = Date.now();\n    timer = setInterval(() => document.getElementById('t').textContent = ((Date.now() - t0) / 1000).toFixed(2), 10);\n  }} else {{\n    clearInterval(timer); timer = null;\n    const off = Math.abs((Date.now() - t0) / 1000 - {g}).toFixed(2);\n    document.getElementById('msg').textContent = 'Off by ' + off + ' seconds';\n  }}\n}}", rng)
def wheel(rng):
    t = T(rng, "Lucky Spin", "Prize Wheel", "Spin to Win")
    return "lucky spin game", page(t, "#p { font-size: 30px; margin: 16px; }", f'<h1>{t}</h1>\n<button onclick="spin()">Spin!</button>\n<div id="p"></div>',
        "const prizes = ['10 points', 'Nothing', '50 points', 'Try again', 'Jackpot!', '5 points'];\nfunction spin() {\n  const p = document.getElementById('p');\n  let n = 0;\n  const id = setInterval(() => {\n    p.textContent = prizes[n % prizes.length]; n++;\n    if (n > 15 + Math.random() * 10) clearInterval(id);\n  }, 80);\n}", rng)
def capquiz(rng):
    t = T(rng, "Capitals Quiz", "World Capitals", "Capital Cities")
    return "capitals quiz", page(t, "#q { font-size: 24px; margin: 12px; }", f'<h1>{t}</h1>\n<div id="q"></div>\n<div id="opts"></div>\n<p>Score: <span id="s">0</span></p>',
        "const qs = [['Japan', 'Tokyo', 'Kyoto'], ['Oman', 'Muscat', 'Sohar'], ['Italy', 'Rome', 'Milan'], ['Egypt', 'Cairo', 'Giza'], ['Canada', 'Ottawa', 'Toronto']];\nlet score = 0, i = 0;\nfunction show() {\n  const [c, right, wrong] = qs[i % qs.length];\n  document.getElementById('q').textContent = 'Capital of ' + c + '?';\n  const o = document.getElementById('opts'); o.innerHTML = '';\n  for (const ans of Math.random() < 0.5 ? [right, wrong] : [wrong, right]) {\n    const b = document.createElement('button'); b.textContent = ans;\n    b.onclick = () => { if (ans === right) score++; document.getElementById('s').textContent = score; i++; show(); };\n    o.appendChild(b);\n  }\n}\nshow();", rng)
def diffsquare(rng):
    t = T(rng, "Spot the Shade", "Different Color", "Sharp Eyes")
    return "spot the different color game", page(t, "#g div { width: 50px; height: 50px; display: inline-block; margin: 3px; border-radius: 6px; }", f'<h1>{t}</h1>\n<div id="g"></div>\n<p>Level: <span id="lv">1</span></p>',
        "let level = 1;\nfunction round() {\n  const g = document.getElementById('g'); g.innerHTML = '';\n  const h = Math.floor(Math.random() * 360), odd = Math.floor(Math.random() * 16), diff = Math.max(4, 30 - level * 2);\n  for (let i = 0; i < 16; i++) {\n    const d = document.createElement('div');\n    d.style.background = 'hsl(' + h + ', 70%, ' + (i === odd ? 50 + diff : 50) + '%)';\n    d.onclick = () => { if (i === odd) { level++; document.getElementById('lv').textContent = level; } round(); };\n    g.appendChild(d);\n    if (i % 4 === 3) g.appendChild(document.createElement('br'));\n  }\n}\nround();", rng)
def bigger(rng):
    t = T(rng, "Pick the Bigger", "Bigger Number", "Which Is Bigger?")
    return "bigger number game", page(t, "#row button { font-size: 30px; width: 110px; }", f'<h1>{t}</h1>\n<div id="row"></div>\n<p>Score: <span id="s">0</span></p>',
        "let score = 0;\nfunction round() {\n  const a = Math.floor(Math.random() * 999), b = Math.floor(Math.random() * 999);\n  const row = document.getElementById('row'); row.innerHTML = '';\n  for (const n of [a, b]) {\n    const btn = document.createElement('button'); btn.textContent = n;\n    btn.onclick = () => { score = n === Math.max(a, b) ? score + 1 : 0; document.getElementById('s').textContent = score; round(); };\n    row.appendChild(btn);\n  }\n}\nround();", rng)
def cookie(rng):
    t = T(rng, "Cookie Clicker", "Cookie Tap", "Cookie Factory")
    return "clicker game", page(t, "#cookie { font-size: 80px; background: none; }\n#n { font-size: 28px; }", f'<h1>{t}</h1>\n<button id="cookie" onclick="add(power)">🍪</button>\n<div id="n">0 cookies</div>\n<button onclick="upgrade()">Upgrade (cost: <span id="cost">10</span>)</button>',
        "let n = 0, power = 1, cost = 10;\nfunction add(k) { n += k; document.getElementById('n').textContent = n + ' cookies'; }\nfunction upgrade() {\n  if (n < cost) return;\n  add(-cost); power++; cost *= 2;\n  document.getElementById('cost').textContent = cost;\n}", rng)
def evenodd(rng):
    t = T(rng, "Even or Odd", "Odd or Even", "Even/Odd")
    return "even or odd game", page(t, "#num { font-size: 56px; margin: 12px; }", f'<h1>{t}</h1>\n<div id="num"></div>\n<button onclick="pick(0)">Even</button>\n<button onclick="pick(1)">Odd</button>\n<p>Score: <span id="s">0</span></p>',
        "let num, score = 0;\nfunction next() { num = Math.floor(Math.random() * 1000); document.getElementById('num').textContent = num; }\nfunction pick(odd) {\n  score = num % 2 === odd ? score + 1 : 0;\n  document.getElementById('s').textContent = score;\n  next();\n}\nnext();", rng)
def emojimatch(rng):
    t = T(rng, "Animal Sounds", "Who Says That?", "Sound Match")
    return "animal sound quiz", page(t, "#q { font-size: 26px; margin: 12px; }\n#opts button { font-size: 30px; background: transparent; }", f'<h1>{t}</h1>\n<div id="q"></div>\n<div id="opts"></div>\n<p>Score: <span id="s">0</span></p>',
        "const qs = [['Moo', '🐮'], ['Woof', '🐶'], ['Meow', '🐱'], ['Quack', '🦆'], ['Oink', '🐷']];\nlet score = 0;\nfunction round() {\n  const [sound, right] = qs[Math.floor(Math.random() * qs.length)];\n  document.getElementById('q').textContent = 'Who says ' + sound + '?';\n  const o = document.getElementById('opts'); o.innerHTML = '';\n  for (const [, e] of qs) {\n    const b = document.createElement('button'); b.textContent = e;\n    b.onclick = () => { if (e === right) score++; document.getElementById('s').textContent = score; round(); };\n    o.appendChild(b);\n  }\n}\nround();", rng)
def countdown(rng):
    s = rng.choice([10, 15, 20]); t = T(rng, "Beat the Clock", "Countdown Sums", "Time Attack")
    return "timed math game", page(t, "#q { font-size: 30px; }\n#t { font-size: 22px; }\ninput { font-size: 20px; width: 90px; padding: 6px; }", f'<h1>{t}</h1>\n<div id="t">{s}</div>\n<div id="q"></div>\n<input id="a" type="number" onkeydown="if (event.key === \'Enter\') check()">\n<p>Score: <span id="s">0</span></p>',
        f"let x, y, score = 0, left = {s};\nfunction next() {{ x = Math.ceil(Math.random() * 9); y = Math.ceil(Math.random() * 9); document.getElementById('q').textContent = x + ' x ' + y; }}\nfunction check() {{\n  const a = document.getElementById('a');\n  if (left > 0 && Number(a.value) === x * y) {{ score++; document.getElementById('s').textContent = score; }}\n  a.value = ''; next();\n}}\nconst id = setInterval(() => {{ left--; document.getElementById('t').textContent = left > 0 ? left : 'Time up!'; if (left <= 0) clearInterval(id); }}, 1000);\nnext();", rng)
def lights(rng):
    t = T(rng, "Lights Out", "Switch Them Off", "Light Puzzle")
    return "lights out puzzle", page(t, "#g button { width: 60px; height: 60px; }\n.on { background: gold !important; }", f'<h1>{t}</h1>\n<p>Turn all the lights off.</p>\n<div id="g"></div>',
        "const on = Array.from({length: 9}, () => Math.random() < 0.5);\nconst g = document.getElementById('g');\nfunction draw() {\n  g.innerHTML = '';\n  on.forEach((v, i) => {\n    const b = document.createElement('button'); b.className = v ? 'on' : '';\n    b.onclick = () => { for (const k of [i, i - 3, i + 3, i % 3 ? i - 1 : -1, i % 3 < 2 ? i + 1 : -1]) if (k >= 0 && k < 9) on[k] = !on[k]; draw(); };\n    g.appendChild(b);\n    if (i % 3 === 2) g.appendChild(document.createElement('br'));\n  });\n}\ndraw();", rng)
def scramble(rng):
    t = T(rng, "Word Scramble", "Unscramble", "Mixed Letters")
    return "word scramble game", page(t, "#w { font-size: 34px; letter-spacing: 4px; margin: 12px; }\ninput { font-size: 20px; padding: 6px; }", f'<h1>{t}</h1>\n<div id="w"></div>\n<input id="in">\n<button onclick="check()">Check</button>\n<p id="msg"></p>',
        "const words = ['planet', 'garden', 'monkey', 'bridge', 'candle'];\nlet word;\nfunction next() {\n  word = words[Math.floor(Math.random() * words.length)];\n  document.getElementById('w').textContent = [...word].sort(() => Math.random() - 0.5).join('');\n}\nfunction check() {\n  const ok = document.getElementById('in').value.trim().toLowerCase() === word;\n  document.getElementById('msg').textContent = ok ? 'Yes!' : 'Not quite';\n  if (ok) { document.getElementById('in').value = ''; next(); }\n}\nnext();", rng)
from games_compact import make as _mk
_c = _mk(page, T)
for _n in ('rps', 'reaction', 'higher', 'mole', 'typing', 'ttt', 'digits', 'mathquiz', 'colorpick', 'oddemoji', 'hangman', 'stopat', 'capquiz', 'diffsquare', 'bigger', 'emojimatch', 'countdown', 'lights', 'scramble'): globals()[_n] = _c[_n]
GAMES = [guess, rps, reaction, clickrace, coin, higher, mole, typing, ttt, digits, dice, mathquiz, catchbtn, colorpick, oddemoji, hangman, stopat, wheel, capquiz, diffsquare, bigger, cookie, evenodd, emojimatch, countdown]
HELD = [lights, scramble]
if __name__ == "__main__":
    import subprocess, tempfile, os, re
    from html.parser import HTMLParser
    rng = random.Random(0); bad = 0; L = []
    for g in GAMES + HELD:
        for _ in range(3):
            name, p = g(rng); L.append(len(p))
            js = re.search(r"<script>\n(.*)\n</script>", p, re.S).group(1)
            f = tempfile.NamedTemporaryFile("w", suffix=".js", delete=False); f.write(js); f.close()
            r = subprocess.run(["node", "--check", f.name], capture_output=True, text=True); os.unlink(f.name)
            if r.returncode: bad += 1; print("JS ERROR", name, r.stderr[:200])
            class P(HTMLParser):
                def __init__(s): super().__init__(); s.st = []
                def handle_starttag(s, t, a):
                    if t not in ("meta", "input", "br"): s.st.append(t)
                def handle_endtag(s, t):
                    if s.st and s.st[-1] == t: s.st.pop()
                    else: raise ValueError("bad close " + t)
            pp = P(); pp.feed(p)
            if pp.st: bad += 1; print("UNCLOSED", name, pp.st)
    print(len(GAMES), "games +", len(HELD), "held | errors:", bad, "| chars max", max(L), "mean", sum(L) // len(L), "(~", max(L) // 3, "tokens max)")
