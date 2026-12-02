import hashlib, os, shutil, sys
SRC = os.path.expanduser("~/xenon/website/site"); OUT = os.path.expanduser("~/xenon/website/deploy/site")
SUPA = "https://vcbqvwgjkjxekfvbrfpr.supabase.co"; KEY = "sb_publishable_TJDm9QsTr_8f23Nf_b9WEw_IsSzV71e"
shutil.rmtree(OUT, ignore_errors=True); shutil.copytree(SRC, OUT)
files = sorted(os.path.join(dp, f) for dp, _, fs in os.walk(SRC) for f in fs)
V = hashlib.sha1(b"".join(open(p, "rb").read() for p in files)).hexdigest()[:10]
for dp, _, fs in os.walk(OUT):
    for f in fs:
        if f.endswith((".html", ".js", ".css", ".webmanifest")) and "vendor" not in dp:
            p = os.path.join(dp, f); s = open(p, encoding="utf-8").read()
            open(p, "w", encoding="utf-8").write(s.replace("%%SUPABASE_URL%%", SUPA).replace("%%SUPABASE_KEY%%", KEY).replace("%%V%%", V))
print("built", len(files), "files, version", V)
