# Open items

Last verified: 2026-12-02

## Waiting on the owner
1. Approve the repo import and structure (`app/`, `website/`, `backend/`, `models/`), with a strict `.gitignore`.
2. Decide the UUID migration: chats and messages use UUIDs today. Only Supabase's auth ids must stay.
3. Review the Qwen removal: `engine_x3.py`, `xenon_sys.txt`, `tzplace.py` and all llama.cpp, GGUF and KV-cache code are deleted from `backend/app.py` (Dec 2, awaiting commit approval). Round-1 fine-tune builders in `models/` still name Qwen3-4B as the data writer; kept as training history.
4. Decide whether the scheduled notes run may push its updates automatically.

## Security and quality
- Enable leaked-password protection in Supabase.
- Save the six Supabase migrations in the repo.
- Rename the leftover `chats.model` constant.
- Run the backend tests and an app build to confirm they pass. Never verified in this session.

## Model work (January plan)
- More pretraining tokens on Modal, then context above 512.
- Fine-tune data with zero repeated answers and hundreds of distinct games, each checked in a headless browser.
- Read all fine-tune data, then run the copy check before release.
- Run real benchmarks for both models.

## App
- Update check only at launch; add a check on return and a banner.
