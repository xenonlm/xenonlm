# Infrastructure

Last verified: 2026-12-02

## Domain and site
- xenonlm.com and www are custom domains of the Cloudflare Worker `xenonlm` (registrar: Cloudflare, expires 2027-11-24). www redirects to the apex.
- The worker serves static files, allows only GET and HEAD, and sets a strict CSP, HSTS, frame denial and nosniff. The preview frame has its own CSP.
- Deploys need a Cloudflare API token that only exists as a GitHub Actions secret in the owner's private repo.

## Hugging Face
- Space `haythamuwu/nano`: public on purpose (a private Space breaks the API). Model repo mounted read-only at `/model`.
- Space variable names: GRADIO_SSR_MODE, MODEL_ID, SUPABASE_URL, SUPABASE_PUBLISHABLE_KEY, XENON_FORMAT (no longer read; the backend is Nano-only), XENON_CTX (1024), XENON_MAX_REPLY (160, 154M only), XENON_THREADS (8), XENON_V2_CALC (0). Secret names: SUPABASE_SECRET_KEY, TAVILY_API_KEY.
- The live 412M is configured through legacy `XENON_V2_*` and `XENON_SECOND_*` names.
- Private repos: `xenon-nano` (live weights), `xenon-nano-v2-base-ckpt` (4.9 GB base checkpoint), `xenon-nano-154m-archive`.

## Supabase (project "Xenon", region ap-south-1)
- Tables: `profiles`, `chats`, `messages`. Bucket `avatars` (public, 5 MB, images only). No edge functions. Six migrations, not yet saved in the repo.
- Row-level security: users read and write only their own rows. Users can insert only user-role messages; assistant messages are written by the server through `save_reply`. All custom functions are executable only by the service role. Triggers limit insert rates.
- Open advisory: leaked-password protection is disabled.
- `chats.model` is a constant left over from an older design.

## Kaggle (free, user haythamidk, all datasets private)
- Datasets: `xenon-nano-v2-data` (10.4 GB), `xenon-nano-v2-mix` (7.9 GB), `xenon-nano-base`, `xenon-nano-chat`, `xenon-nano-code`, `xenon-nano-r2`, `xenon-nano-eval-weights`, `xenon-ct2-tools`, `xenon-app-src`.
- Kernels: fine-tune (`xenon-nano-ftrain`), conversion (`xenon-nano-ct2`), app build (`xenon-app-build`), data builders, smoke and dry runs.

## Modal
Base-model pretraining only. The monthly budget was used up on 2026-12-02. Any spend needs the owner's approval.

## Search
Tavily, 1,000 searches per month. Real responses used for training are cached privately and must not be lost or published.
