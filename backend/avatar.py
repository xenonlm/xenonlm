"""Profile picture: crop every frame of an uploaded image to a square and shrink it to at most 256x256 (saved as a GIF).
Plain PIL, no server code, so it can be tested alone (tests/test_avatar.py). The limits stop a small file that unpacks into a huge picture from using all the memory."""
import base64, io
from PIL import Image, ImageSequence

MAX_PIXELS = 25_000_000          # width x height of the upload
MAX_FRAMES = 300
MAX_TOTAL_PIXELS = 150_000_000   # width x height x frames (decoding time and memory)
MAX_OUT = int(4.5 * 1024 * 1024)
Image.MAX_IMAGE_PIXELS = MAX_PIXELS * 2   # PIL itself refuses anything far past the limit

def crop_gif(raw: bytes, x: float, y: float, size: float) -> str:
    """-> base64 GIF, or 'ERR ...' with a message for the user."""
    im = Image.open(io.BytesIO(raw)); w, h = im.size; n = getattr(im, "n_frames", 1)
    if w * h > MAX_PIXELS or n > MAX_FRAMES or w * h * n > MAX_TOTAL_PIXELS:
        return "ERR That image is too large (max 25 megapixels and 300 frames)."
    size = max(8.0, min(float(size), float(min(w, h)))); x = max(0.0, min(float(x), w - size)); y = max(0.0, min(float(y), h - size))
    box = (round(x), round(y), round(x + size), round(y + size))
    frames, durs = [], []
    for fr in ImageSequence.Iterator(im):
        durs.append(fr.info.get("duration", im.info.get("duration", 80)) or 80)
        frames.append(fr.convert("RGBA").crop(box).resize((256, 256), Image.LANCZOS))   # shrink at once: memory stays small whatever the upload size
    side, step = 256, 1
    for _ in range(8):
        fr = frames[::step]; du = [sum(durs[i:i + step]) for i in range(0, len(durs), step)]
        sized = [f.resize((side, side), Image.LANCZOS) for f in fr]
        buf = io.BytesIO()
        sized[0].save(buf, format="GIF", save_all=True, append_images=sized[1:], duration=du, loop=0, optimize=True, disposal=2)
        if buf.tell() <= MAX_OUT:
            return base64.b64encode(buf.getvalue()).decode()
        if side > 160: side = int(side * 0.8)
        else: step += 1
    return "ERR Couldn't shrink this GIF enough."
