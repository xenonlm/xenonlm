import datetime, hashlib, html, json, os, shutil, subprocess, sys
SRC = os.path.expanduser("~/xenon/website/site"); OUT = os.path.expanduser("~/xenon/website/deploy/site")
SUPA = "https://vcbqvwgjkjxekfvbrfpr.supabase.co"; KEY = "sb_publishable_TJDm9QsTr_8f23Nf_b9WEw_IsSzV71e"
shutil.rmtree(OUT, ignore_errors=True); shutil.copytree(SRC, OUT)
files = sorted(os.path.join(dp, f) for dp, _, fs in os.walk(SRC) for f in fs)
V = hashlib.sha1(b"".join(open(p, "rb").read() for p in files)).hexdigest()[:10]
APPV = str(json.load(open(os.path.join(SRC, "app-version.json")))["versionName"])
if not all(c.isdigit() or c == "." for c in APPV): sys.exit("bad versionName")
MAXR = str(int(next(m for m in json.load(open(os.path.join(SRC, "models.json")))["models"] if m.get("name") == "Xenon-Nano")["maxReply"]))
pol = json.load(open(os.path.join(SRC, "privacy.json")))
paras = [(str(x.get("h") or ""), [str(t) for t in x.get("p", []) if t]) for x in pol["sections"]]
if not any(ps for _, ps in paras): sys.exit("empty privacy policy")
PH = "\n".join((f"        <h3>{html.escape(h)}</h3>\n" if h else "") + "\n".join(f"        <p>{html.escape(t)}</p>" for t in ps) for h, ps in paras)
PM = "\n\n".join((f"### {h}\n\n" if h else "") + "\n".join(f"- {t}" for t in ps) for h, ps in paras)
try: DAY = subprocess.run(["git", "-C", SRC, "log", "-1", "--format=%cs", "--", "."], capture_output=True, text=True, timeout=20).stdout.strip()
except Exception: DAY = ""
if len(DAY) != 10: DAY = datetime.date.today().isoformat()
open(os.path.join(OUT, "sitemap.xml"), "w", encoding="utf-8").write(f'''<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
  <url><loc>https://xenonlm.com/</loc><lastmod>{DAY}</lastmod></url>
  <url><loc>https://xenonlm.com/privacy</loc><lastmod>{DAY}</lastmod></url>
  <url><loc>https://xenonlm.com/terms</loc><lastmod>{DAY}</lastmod></url>
</urlset>
''')
cfg = json.load(open(os.path.join(SRC, "..", "config", "app-config.json"), encoding="utf-8"))
if cfg.get("v") != 1 or not isinstance(cfg.get("strings", {}), dict) or not isinstance(cfg.get("flags", {}), dict): sys.exit("bad app-config")
cfg["serial"] = int(datetime.datetime.now(datetime.timezone.utc).timestamp())
CP = json.dumps(cfg, ensure_ascii=False, separators=(",", ":"), sort_keys=True)
if len(CP.encode()) > 60000: sys.exit("app-config too big")
open(os.path.join(OUT, "app-config.json"), "w", encoding="utf-8").write(CP)
for dp, _, fs in os.walk(OUT):
    for f in fs:
        if f.endswith((".html", ".js", ".css", ".webmanifest", ".txt")) and "vendor" not in dp:
            p = os.path.join(dp, f); s = open(p, encoding="utf-8").read()
            s = s.replace("%%SUPABASE_URL%%", SUPA).replace("%%SUPABASE_KEY%%", KEY).replace("%%V%%", V).replace("%%APPV%%", APPV).replace("%%MAXREPLY%%", MAXR)
            open(p, "w", encoding="utf-8").write(s.replace("%%PRIVACY%%", PH).replace("%%PRIVACY_MD%%", PM))
print("built", len(files), "files, version", V)
