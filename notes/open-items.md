# Open items

Last verified: 2026-12-02

## Waiting on the owner
1. Approve the repo import and structure (`app/`, `website/`, `backend/`, `models/`), with a strict `.gitignore`.
2. Decide the UUID migration: chats and messages use UUIDs today. Only Supabase's auth ids must stay.
3. Decide whether the retired Qwen engine files (`engine_x3.py`, `xenon_sys.txt`) are deleted.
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
