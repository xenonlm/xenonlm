# Open items

Last verified: 2026-12-05

## Waiting on the owner
1. Done: the repo import and structure are on `main` (commit 5d8a7ea, approved by the owner).
2. Decide the UUID migration: chats and messages use UUIDs today. Only Supabase's auth ids must stay.
3. Review the Qwen removal: `engine_x3.py`, `xenon_sys.txt`, `tzplace.py` and all llama.cpp, GGUF and KV-cache code are deleted from `backend/app.py` (committed in 5d8a7ea, Dec 2). The Hugging Face Space still runs the old files until redeployed. Round-1 fine-tune builders in `models/` still name Qwen3-4B as the data writer; kept as training history.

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
