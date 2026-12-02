"""compact rewrites of the games that were over the token budget (same games, terser code); imported by games.py"""
def make(page, T):
    def rps(rng):
        t = T(rng, "Rock Paper Scissors", "RPS", "Rock, Paper, Scissors")
        return "rock paper scissors", page(t, "", f'<h1>{t}</h1>\n<button onclick="play(0)">Rock</button>\n<button onclick="play(1)">Paper</button>\n<button onclick="play(2)">Scissors</button>\n<p id="r"></p>',
            "const names = ['Rock', 'Paper', 'Scissors'];\nfunction play(me) {\n  const cpu = Math.floor(Math.random() * 3);\n  const res = me === cpu ? 'Draw' : (me - cpu + 3) % 3 === 1 ? 'You win' : 'You lose';\n  document.getElementById('r').textContent = 'Computer: ' + names[cpu] + '. ' + res + '!';\n}", rng)
    def reaction(rng):
        t = T(rng, "Reaction Time", "How Fast Are You?", "Reaction Test")
        return "reaction time test", page(t, "#b { width: 200px; height: 120px; margin: auto; background: gray; }", f'<h1>{t}</h1>\n<div id="b" onclick="hit()"></div>\n<p id="m">Click the box when it turns green.</p>',
            "let t0 = 0;\nconst b = document.getElementById('b');\nsetTimeout(() => { b.style.background = 'green'; t0 = Date.now(); }, 1000 + Math.random() * 3000);\nfunction hit() {\n  if (t0) document.getElementById('m').textContent = (Date.now() - t0) + ' ms! Reload to try again.';\n}", rng)
    def higher(rng):
        t = T(rng, "Higher or Lower", "Higher Lower", "Hi-Lo")
        return "higher or lower game", page(t, "#n { font-size: 50px; }", f'<h1>{t}</h1>\n<div id="n"></div>\n<button onclick="go(1)">Higher</button>\n<button onclick="go(-1)">Lower</button>\n<p id="m"></p>',
            "let cur = roll();\ndocument.getElementById('n').textContent = cur;\nfunction roll() { return Math.ceil(Math.random() * 100); }\nfunction go(d) {\n  const next = roll();\n  const ok = d > 0 ? next >= cur : next <= cur;\n  document.getElementById('m').textContent = ok ? 'Right!' : 'Wrong!';\n  cur = next;\n  document.getElementById('n').textContent = cur;\n}", rng)
    def mole(rng):
        t = T(rng, "Whack-a-Mole", "Whack the Mole", "Mole Hunt")
        return "whack-a-mole", page(t, "#g button { width: 60px; height: 60px; margin: 3px; font-size: 26px; }", f'<h1>{t}</h1>\n<div id="g"></div>\n<p>Score: <span id="s">0</span></p>',
            "let score = 0, mole = 0;\nconst g = document.getElementById('g');\nfor (let i = 0; i < 9; i++) {\n  g.innerHTML += '<button onclick=\"hit(' + i + ')\"></button>' + (i % 3 == 2 ? '<br>' : '');\n}\nfunction hit(i) { if (i === mole) document.getElementById('s').textContent = ++score; }\nsetInterval(() => {\n  g.querySelectorAll('button').forEach(b => b.textContent = '');\n  mole = Math.floor(Math.random() * 9);\n  g.querySelectorAll('button')[mole].textContent = '🐹';\n}, 900);", rng)
    def typing(rng):
        t = T(rng, "Typing Test", "Type Fast", "Speed Typing")
        return "typing speed game", page(t, "#w { font-size: 30px; }", f'<h1>{t}</h1>\n<div id="w"></div>\n<input id="i" oninput="check()">\n<p>Score: <span id="s">0</span></p>',
            "const words = ['apple', 'river', 'tiger', 'music', 'rocket'];\nlet score = 0;\nconst $ = id => document.getElementById(id);\nfunction next() { $('w').textContent = words[Math.floor(Math.random() * words.length)]; }\nfunction check() {\n  if ($('i').value === $('w').textContent) { $('s').textContent = ++score; $('i').value = ''; next(); }\n}\nnext();", rng)
    def ttt(rng):
        t = T(rng, "Tic Tac Toe", "Tic-Tac-Toe", "X and O")
        return "tic tac toe", page(t, "#g button { width: 60px; height: 60px; font-size: 26px; margin: 2px; }", f'<h1>{t}</h1>\n<div id="g"></div>\n<p id="m"></p>',
            "let turn = 'X';\nconst g = document.getElementById('g');\nfor (let i = 0; i < 9; i++) g.innerHTML += '<button onclick=\"put(this)\"></button>' + (i % 3 == 2 ? '<br>' : '');\nconst wins = ['012', '345', '678', '036', '147', '258', '048', '246'];\nfunction put(b) {\n  const c = g.querySelectorAll('button');\n  if (b.textContent || document.getElementById('m').textContent.includes('wins')) return;\n  b.textContent = turn;\n  const won = wins.some(w => [...w].every(i => c[i].textContent === turn));\n  document.getElementById('m').textContent = won ? turn + ' wins!' : '';\n  turn = turn === 'X' ? 'O' : 'X';\n}", rng)
    def digits(rng):
        n = rng.choice([4, 5, 6]); t = T(rng, "Memory Digits", "Remember the Number", "Memory Test")
        return "memory game", page(t, "#d { font-size: 36px; }", f'<h1>{t}</h1>\n<div id="d"></div>\n<input id="i">\n<button onclick="check()">Check</button>\n<p id="m"></p>',
            f"const num = String(Math.floor({10 ** (n - 1)} + Math.random() * {9 * 10 ** (n - 1)}));\nconst $ = id => document.getElementById(id);\n$('d').textContent = num;\nsetTimeout(() => $('d').textContent = '?', 2000);\nfunction check() {{\n  $('m').textContent = $('i').value === num ? 'Correct!' : 'It was ' + num;\n}}", rng)
    def mathquiz(rng):
        m = rng.choice([10, 20, 50]); t = T(rng, "Math Quiz", "Quick Maths", "Sum Sprint")
        return "math quiz game", page(t, "#q { font-size: 30px; }", f'<h1>{t}</h1>\n<div id="q"></div>\n<input id="a">\n<button onclick="check()">Answer</button>\n<p>Score: <span id="s">0</span></p>',
            f"let x, y, score = 0;\nconst $ = id => document.getElementById(id);\nfunction next() {{\n  x = Math.ceil(Math.random() * {m}); y = Math.ceil(Math.random() * {m});\n  $('q').textContent = x + ' + ' + y;\n}}\nfunction check() {{\n  if (+$('a').value === x + y) $('s').textContent = ++score;\n  $('a').value = ''; next();\n}}\nnext();", rng)
    def colorpick(rng):
        t = T(rng, "Color Match", "Click the Color", "Color Quiz")
        return "color matching game", page(t, "#r button { width: 60px; height: 60px; }", f'<h1>{t}</h1>\n<p>Click <b id="c"></b></p>\n<div id="r"></div>\n<p>Score: <span id="s">0</span></p>',
            "const cols = ['red', 'blue', 'green', 'orange'];\nlet target, score = 0;\nconst $ = id => document.getElementById(id);\nfunction round() {\n  target = cols[Math.floor(Math.random() * 4)];\n  $('c').textContent = target;\n  $('r').innerHTML = cols.map(c => '<button style=\"background:' + c + '\" onclick=\"pick(\\'' + c + '\\')\"></button>').join(' ');\n}\nfunction pick(c) { if (c === target) $('s').textContent = ++score; round(); }\nround();", rng)
    def oddemoji(rng):
        a, b = rng.choice([("🍎", "🍏"), ("😀", "😃"), ("🐱", "🐯"), ("⭐", "🌟")]); t = T(rng, "Odd One Out", "Spot the Odd One", "Find It")
        return "odd one out game", page(t, "#g { font-size: 30px; }", f'<h1>{t}</h1>\n<div id="g"></div>\n<p>Score: <span id="s">0</span></p>',
            f"let score = 0, odd;\nfunction round() {{\n  odd = Math.floor(Math.random() * 12);\n  let h = '';\n  for (let i = 0; i < 12; i++) h += '<span onclick=\"pick(' + i + ')\">' + (i === odd ? '{b}' : '{a}') + '</span>' + (i % 4 == 3 ? '<br>' : '');\n  document.getElementById('g').innerHTML = h;\n}}\nfunction pick(i) {{ if (i === odd) document.getElementById('s').textContent = ++score; round(); }}\nround();", rng)
    def hangman(rng):
        t = T(rng, "Guess the Word", "Word Guess", "Letter Hunt")
        return "word guessing game", page(t, "#w { font-size: 30px; letter-spacing: 6px; }", f'<h1>{t}</h1>\n<div id="w"></div>\n<input id="l" maxlength="1">\n<button onclick="guess()">Guess</button>\n<p id="m"></p>',
            "const word = ['banana', 'castle', 'dragon', 'pirate'][Math.floor(Math.random() * 4)];\nlet found = '', lives = 6;\nconst $ = id => document.getElementById(id);\nfunction show() { $('w').textContent = [...word].map(c => found.includes(c) ? c : '_').join(''); }\nfunction guess() {\n  const c = $('l').value; $('l').value = '';\n  if (word.includes(c)) found += c; else lives--;\n  show();\n  $('m').textContent = lives > 0 ? 'Lives: ' + lives : 'Game over! It was ' + word;\n}\nshow();", rng)
    def stopat(rng):
        g = rng.choice([3, 5, 7]); t = T(rng, "Stop the Clock", f"Stop at {g}", "Perfect Timing")
        return "timing game", page(t, "", f'<h1>{t}</h1>\n<p>Press start, then stop at exactly {g} seconds (no timer shown!)</p>\n<button onclick="go()">Start / Stop</button>\n<p id="m"></p>',
            f"let t0 = 0;\nfunction go() {{\n  if (!t0) {{ t0 = Date.now(); return; }}\n  const s = (Date.now() - t0) / 1000;\n  document.getElementById('m').textContent = s.toFixed(2) + ' s, off by ' + Math.abs(s - {g}).toFixed(2);\n  t0 = 0;\n}}", rng)
    def capquiz(rng):
        t = T(rng, "Capitals Quiz", "World Capitals", "Capital Cities")
        return "capitals quiz", page(t, "", f'<h1>{t}</h1>\n<p id="q"></p>\n<input id="a">\n<button onclick="check()">Answer</button>\n<p>Score: <span id="s">0</span></p>',
            "const qs = [['Japan', 'tokyo'], ['Oman', 'muscat'], ['Italy', 'rome'], ['Egypt', 'cairo']];\nlet i = 0, score = 0;\nconst $ = id => document.getElementById(id);\nfunction show() { $('q').textContent = 'Capital of ' + qs[i % 4][0] + '?'; }\nfunction check() {\n  if ($('a').value.trim().toLowerCase() === qs[i % 4][1]) $('s').textContent = ++score;\n  $('a').value = ''; i++; show();\n}\nshow();", rng)
    def diffsquare(rng):
        t = T(rng, "Spot the Shade", "Different Color", "Sharp Eyes")
        return "spot the different color game", page(t, "#g span { display: inline-block; width: 50px; height: 50px; margin: 2px; }", f'<h1>{t}</h1>\n<div id="g"></div>\n<p>Score: <span id="s">0</span></p>',
            "let score = 0, odd;\nfunction round() {\n  const h = Math.floor(Math.random() * 360); odd = Math.floor(Math.random() * 9);\n  let html = '';\n  for (let i = 0; i < 9; i++) html += '<span onclick=\"pick(' + i + ')\" style=\"background:hsl(' + h + ',70%,' + (i === odd ? 62 : 50) + '%)\"></span>' + (i % 3 == 2 ? '<br>' : '');\n  document.getElementById('g').innerHTML = html;\n}\nfunction pick(i) { if (i === odd) document.getElementById('s').textContent = ++score; round(); }\nround();", rng)
    def bigger(rng):
        t = T(rng, "Pick the Bigger", "Bigger Number", "Which Is Bigger?")
        return "bigger number game", page(t, "", f'<h1>{t}</h1>\n<button id="a" onclick="pick(this)"></button>\n<button id="b" onclick="pick(this)"></button>\n<p>Score: <span id="s">0</span></p>',
            "let score = 0;\nconst $ = id => document.getElementById(id);\nfunction round() {\n  $('a').textContent = Math.floor(Math.random() * 999);\n  $('b').textContent = Math.floor(Math.random() * 999);\n}\nfunction pick(btn) {\n  const other = btn.id === 'a' ? $('b') : $('a');\n  score = +btn.textContent >= +other.textContent ? score + 1 : 0;\n  $('s').textContent = score; round();\n}\nround();", rng)
    def emojimatch(rng):
        t = T(rng, "Animal Sounds", "Who Says That?", "Sound Match")
        return "animal sound quiz", page(t, "", f'<h1>{t}</h1>\n<p id="q"></p>\n<div id="o"></div>\n<p>Score: <span id="s">0</span></p>',
            "const qs = [['Moo', '🐮'], ['Woof', '🐶'], ['Meow', '🐱'], ['Quack', '🦆']];\nlet ans, score = 0;\nconst $ = id => document.getElementById(id);\nfunction round() {\n  const [s, e] = qs[Math.floor(Math.random() * 4)]; ans = e;\n  $('q').textContent = 'Who says ' + s + '?';\n  $('o').innerHTML = qs.map(q => '<button onclick=\"pick(this)\">' + q[1] + '</button>').join(' ');\n}\nfunction pick(b) { if (b.textContent === ans) $('s').textContent = ++score; round(); }\nround();", rng)
    def countdown(rng):
        s = rng.choice([10, 15, 20]); t = T(rng, "Beat the Clock", "Countdown Sums", "Time Attack")
        return "timed math game", page(t, "", f'<h1>{t}</h1>\n<p>Time: <span id="t">{s}</span> | Score: <span id="s">0</span></p>\n<p id="q"></p>\n<input id="a">\n<button onclick="check()">OK</button>',
            f"let x, y, score = 0, left = {s};\nconst $ = id => document.getElementById(id);\nfunction next() {{ x = Math.ceil(Math.random() * 9); y = Math.ceil(Math.random() * 9); $('q').textContent = x + ' x ' + y; }}\nfunction check() {{\n  if (left > 0 && +$('a').value === x * y) $('s').textContent = ++score;\n  $('a').value = ''; next();\n}}\nsetInterval(() => {{ if (left > 0) $('t').textContent = --left; }}, 1000);\nnext();", rng)
    def lights(rng):
        t = T(rng, "Lights Out", "Switch Them Off", "Light Puzzle")
        return "lights out puzzle", page(t, "#g button { width: 50px; height: 50px; margin: 2px; }\n.on { background: gold; }", f'<h1>{t}</h1>\n<p>Turn all the lights off.</p>\n<div id="g"></div>',
            "const g = document.getElementById('g');\nfor (let i = 0; i < 9; i++) g.innerHTML += '<button class=\"' + (Math.random() < 0.5 ? 'on' : '') + '\" onclick=\"flip(' + i + ')\"></button>' + (i % 3 == 2 ? '<br>' : '');\nfunction flip(i) {\n  const b = g.querySelectorAll('button');\n  for (const k of [i, i - 3, i + 3, i % 3 ? i - 1 : -1, i % 3 < 2 ? i + 1 : -1]) if (b[k]) b[k].classList.toggle('on');\n}", rng)
    def scramble(rng):
        t = T(rng, "Word Scramble", "Unscramble", "Mixed Letters")
        return "word scramble game", page(t, "#w { font-size: 30px; }", f'<h1>{t}</h1>\n<div id="w"></div>\n<input id="i">\n<button onclick="check()">Check</button>\n<p id="m"></p>',
            "const word = ['planet', 'garden', 'monkey', 'candle'][Math.floor(Math.random() * 4)];\nconst $ = id => document.getElementById(id);\n$('w').textContent = [...word].sort(() => Math.random() - 0.5).join('');\nfunction check() {\n  $('m').textContent = $('i').value.trim().toLowerCase() === word ? 'Yes!' : 'Not quite';\n}", rng)
    return locals()
