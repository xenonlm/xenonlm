"""Run: python3 tests/test_chat_temp.py (from the backend folder). Per-chat temperature input is clamped and junk is ignored."""
import os, ast; os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
tree = ast.parse(open("app.py").read())
fn = next(n for n in tree.body if isinstance(n, ast.FunctionDef) and n.name == "_temp")
g = {}; exec(compile(ast.Module([fn], []), "app.py", "exec"), g); t = g["_temp"]
cases = [(0.4, 0.4), ("0.75", 0.75), (0, 0.0), (1.5, 1.5), (0.333, 0.33), (-1, -1.0), (-0.01, -1.0), (1.51, -1.0), (2, -1.0),
         ("nan", -1.0), ("inf", -1.0), (float("nan"), -1.0), (None, -1.0), ("abc", -1.0), ([], -1.0), ({}, -1.0), (True, 1.0), ("1e400", -1.0)]
bad = [(i, t(i), e) for i, e in cases if t(i) != e]
print("ok", len(cases)) if not bad else print("FAIL", bad); raise SystemExit(1 if bad else 0)
