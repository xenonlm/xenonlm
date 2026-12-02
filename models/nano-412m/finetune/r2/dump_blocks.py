import sys,os,json,hashlib,importlib
sys.path.insert(0,os.path.expanduser("~/xenon/backend")); import search as S
D=os.path.expanduser("~/xenon/models/nano-412M-v2/private/search_raw")
Q=importlib.import_module(sys.argv[1]).Q; a,b=int(sys.argv[2]),int(sys.argv[3])
for i,(u,q) in enumerate(Q[a:b],a):
    r=json.load(open(os.path.join(D,hashlib.sha1(q.lower().encode()).hexdigest()[:16]+".json")))
    print(f"#{i} U: {u}\n"+S.nano_block(S.process_raw(r["raw"],q)).replace("\n[","\n  [")[:900]+"\n")
