# Infrastructure

Last verified: 2026-12-15

## Domain and site
- xenonlm.com and www are custom domains of the Cloudflare Worker `xenonlm` (registrar: Cloudflare, expires 2027-11-24). www redirects to the apex.
- The worker serves static files, allows only GET and HEAD, and sets a strict CSP, HSTS, frame denial and nosniff. The preview frame has its own CSP.
- Deploys need a Cloudflare API token that only exists as a GitHub Actions secret in the owner's private repo.

## Hugging Face
- Space `haythamuwu/nano`: public on purpose (a private Space breaks the API). Model repo mounted read-only at `/model`.
- Space variable names: GRADIO_SSR_MODE, MODEL_ID, SUPABASE_URL, SUPABASE_PUBLISHABLE_KEY, XENON_FORMAT (still read, default v3; x3 or nano would switch on the dormant Qwen path), XENON_CTX (1024), XENON_MAX_REPLY (160, 154M only), XENON_THREADS (8), XENON_V2_CALC (0). Live values were last read on Dec 2 (the Space settings are not readable from the automated run). Other names the code reads, with code defaults: XENON_OFFLINE, XENON_CT2 (1), XENON_CT2_TYPE (int8), XENON_SECOND_DIR (v3), XENON_SECOND_MAX_REPLY (448), XENON_V2 (1), XENON_V2_TEMP (0.3), XENON_V2_REP (1.0), XENON_V2_CALC (on unless 0), XENON_STT_FAST (base.en), XENON_STT_THREADS (min(4, CPUs)); XENON_THREADS defaults to min(CPUs, 8). Secret names: SUPABASE_SECRET_KEY, TAVILY_API_KEY.
- The private repo's Deploy backend workflow uploads `backend/` to the Space on each push (last success Dec 15, 7:33 PM). The Space still holds the retired `engine_x3.py`, `xenon_sys.txt` and `tzplace.py` (checked Dec 15).
- The live 412M is configured through legacy `XENON_V2_*` and `XENON_SECOND_*` names.
- Private repos: `xenon-nano` (live weights), `xenon-nano-v2-base-ckpt` (4.9 GB base checkpoint), `xenon-nano-154m-archive`.

## Supabase (project "Xenon", region ap-south-1)
- Dec 5, Dec 10 and Dec 15: the Supabase connector in the automated run lists only two other projects, so the claims below were not re-checked and stay as verified on Dec 2.
- Tables: `profiles`, `chats`, `messages`. Bucket `avatars` (public, 5 MB, images only). No edge functions. Six migrations, not yet saved in the repo.
- Row-level security: users read and write only their own rows. Users can insert only user-role messages; assistant messages are written by the server through `save_reply`. All custom functions are executable only by the service role. Triggers limit insert rates.
- Open advisory: leaked-password protection is disabled.
- `chats.model` is a constant left over from an older design.

## Kaggle (free, user haythamidk, all datasets private)
- Datasets: `xenon-nano-v2-data` (10.4 GB), `xenon-nano-v2-mix` (7.9 GB), `xenon-nano-base`, `xenon-nano-chat`, `xenon-nano-code`, `xenon-nano-r2`, `xenon-nano-eval-weights`, `xenon-ct2-tools`, `xenon-app-src`.
- Kernels: fine-tune (`xenon-nano-ftrain`), conversion (`xenon-nano-ct2`), app build (`xenon-app-build`), data builders, smoke and dry runs.

Not re-checked on Dec 15 (no access from the automated run): Cloudflare registrar and expiry, Kaggle names and kernels, Space visibility.

## Modal
Base-model pretraining only. The monthly budget was used up on 2026-12-02. Any spend needs the owner's approval.

## Search
Tavily; `backend/search.py` caps everyone together at 180 searches a week (comment: plan allows 200 a week) and each person at 20 an hour and 15 a day. The earlier note of 1,000 a month is unconfirmed; check the Tavily plan. Real responses used for training are cached in the private repo (120 files under `models/nano-412M-v2/private/search_raw/`, none in this mirror) and must not be lost or published.
