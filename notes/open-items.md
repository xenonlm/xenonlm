# Open items

Last verified: 2026-12-15

## Waiting on the owner
1. Done: the repo import and structure are on `main` (commit 5d8a7ea, approved by the owner).
2. Decide the UUID migration: chats and messages use UUIDs today. Only Supabase's auth ids must stay.
3. Finish the Qwen removal: `backend/app.py` still has the llama.cpp, GGUF and `engine_x3` code behind `XENON_FORMAT` (dormant at the default v3). The private repo and the Space still hold `engine_x3.py`, `xenon_sys.txt` and `tzplace.py`; this mirror does not. Round-1 fine-tune builders in `models/` still name Qwen3-4B as the data writer; kept as training history.

## Security and quality
- Enable leaked-password protection in Supabase.
- Save the six Supabase migrations in the repo.
- Rename the leftover `chats.model` constant.
- Done: backend tests pass in the Deploy backend workflow and the app builds in Publish app (both Dec 15).

## Model work (January plan)
- More pretraining tokens on Modal, then context above 512.
- Fine-tune data with zero repeated answers and hundreds of distinct games, each checked in a headless browser.
- Read all fine-tune data, then run the copy check before release.
- Run real benchmarks for both models.

## App
- Update check only at launch; add a check on return and a banner.
