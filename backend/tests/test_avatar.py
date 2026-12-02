"""Run: python3 tests/test_avatar.py   (from the backend folder). Checks the profile-picture limits and that a normal GIF still works."""
import base64, io, os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
from PIL import Image
import avatar

def gif(w, h, frames):
    fs = [Image.new("RGB", (w, h), (i * 7 % 255, 80, 160)) for i in range(frames)]
    b = io.BytesIO(); fs[0].save(b, format="GIF", save_all=True, append_images=fs[1:], duration=80, loop=0); return b.getvalue()

ok = True
def check(name, cond):
    global ok; ok = ok and cond; print(("PASS " if cond else "FAIL ") + name)

r = avatar.crop_gif(gif(400, 300, 5), 20, 10, 200)
check("normal 5-frame GIF is accepted", not r.startswith("ERR") and Image.open(io.BytesIO(base64.b64decode(r))).size == (256, 256))
check("a still image works", not avatar.crop_gif(gif(300, 300, 1), 0, 0, 300).startswith("ERR"))
check("too many pixels is refused", avatar.crop_gif(gif(6000, 5000, 1), 0, 0, 100).startswith("ERR"))
check("too many frames is refused", avatar.crop_gif(gif(40, 40, 320), 0, 0, 40).startswith("ERR"))
check("many pixels x many frames is refused", avatar.crop_gif(gif(1000, 1000, 200), 0, 0, 500).startswith("ERR"))
try: avatar.crop_gif(b"not an image", 0, 0, 10); check("garbage input raises (the server turns it into an error message)", False)
except Exception: check("garbage input raises (the server turns it into an error message)", True)
sys.exit(0 if ok else 1)
