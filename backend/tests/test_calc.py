"""Run: python3 tests/test_calc.py (from the backend folder). Plain arithmetic is answered exactly; everything else returns None (goes to the model)."""
import os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import calc
CASES = {"1+1": "1 + 1 = 2", "what is 7 x 8": "7 x 8 = 56", "85% of 240": "85% of 240 = 204", "(3+4)*5": "(3 + 4) x 5 = 35", "12 plus 30": "12 + 30 = 42", "-4 + 10": "-4 + 10 = 6", "2^10": "2^10 = 1024", "5/0": "I can't divide by zero.",
         "hello": None, "2024": None, "what is 5": None, "call me at 555-1234": None, "2**999": None, "__import__('os')": None, "9" * 40 + "+1": None, "write 1+1 in python": None, "": None}
bad = [(q, calc.answer(q), want) for q, want in CASES.items() if calc.answer(q) != want]
print("FAIL" if bad else "PASS", bad or f"{len(CASES)} cases"); sys.exit(1 if bad else 0)
