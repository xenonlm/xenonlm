"""Exact answers for plain arithmetic ("1+1", "what is 85% of 240?"). Only a message that is nothing but arithmetic is handled; everything else goes to the model."""
import ast, operator as op, re

_OPS = {ast.Add: op.add, ast.Sub: op.sub, ast.Mult: op.mul, ast.Div: op.truediv, ast.FloorDiv: op.floordiv, ast.Mod: op.mod, ast.Pow: op.pow}
_WORDS = [(r"\bplus\b", "+"), (r"\bminus\b", "-"), (r"\b(times|multiplied by)\b", "*"), (r"\b(divided by|over)\b", "/"), (r"\bto the power of\b", "**")]
_LEAD = re.compile(r"^(what is|what's|whats|calculate|compute|solve|how much is|tell me)\s+", re.I)
_PCT = re.compile(r"^(-?\d+(?:\.\d+)?)\s*%\s*of\s*(-?\d+(?:\.\d+)?)$", re.I)

def _num(x):
    if isinstance(x, float):
        if x != x or abs(x) == float("inf"): raise ValueError
        s = f"{x:.8f}".rstrip("0").rstrip("."); return s or "0"
    return str(x)

def _ev(n):
    if isinstance(n, ast.Constant) and isinstance(n.value, (int, float)) and not isinstance(n.value, bool): return n.value
    if isinstance(n, ast.UnaryOp) and isinstance(n.op, (ast.USub, ast.UAdd)): v = _ev(n.operand); return -v if isinstance(n.op, ast.USub) else v
    if isinstance(n, ast.BinOp) and type(n.op) in _OPS:
        a, b = _ev(n.left), _ev(n.right)
        if isinstance(n.op, ast.Pow) and (abs(b) > 64 or abs(a) > 1e6): raise ValueError
        r = _OPS[type(n.op)](a, b)
        if abs(r) > 1e15: raise ValueError
        return r
    raise ValueError

def answer(text):
    """returns the reply text, or None when the message is not plain arithmetic"""
    t = str(text or "").strip()
    if not t or len(t) > 60: return None
    t = _LEAD.sub("", t.lower()).rstrip(" ?=.!").strip()
    for p, r in _WORDS: t = re.sub(p, r, t)
    t = t.replace("×", "*").replace("÷", "/").replace("^", "**").replace(",", "")
    t = re.sub(r"(?<=\d)\s*x\s*(?=[\d(])", "*", t)
    t = re.sub(r"\s+", " ", t).strip()
    m = _PCT.match(t)
    try:
        if m: a, b = float(m.group(1)), float(m.group(2)); return f"{m.group(1)}% of {m.group(2)} = {_num(round(a * b / 100, 8))}"
        if not re.fullmatch(r"[\d\s+\-*/().%]+", t) or not re.search(r"\d", t) or not re.search(r"(?<=[\d)])\s*(\*\*|[+\-*/%]|//)\s*[\d(\-]", t): return None
        if "%" in t: return None
        v = _ev(ast.parse(t, mode="eval").body)
    except ZeroDivisionError: return "I can't divide by zero."
    except (ValueError, SyntaxError, RecursionError, OverflowError): return None
    if isinstance(v, float) and v == int(v) and abs(v) < 1e15: v = int(v)
    shown = re.sub(r"\*\*", "^", t); shown = re.sub(r"(?<=[\d)])\s*([+\-*/])\s*", lambda x: f" {x.group(1) if x.group(1) != '*' else 'x'} ", shown); shown = re.sub(r"\s+", " ", shown).strip()
    return f"{shown} = {_num(v)}"
