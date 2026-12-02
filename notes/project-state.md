# Project state

Last verified: 2026-12-02

## What Xenon is
An AI model line trained from scratch by the owner: Xenon-Nano. Two models exist: 154M and 412M parameters. Both use the owner's own PyTorch code and a 32,000-token BPE tokenizer. Lite and full Xenon tiers do not exist; the earlier Qwen-based attempts are retired and out of scope.

## What is live
| Part | Where | Notes |
|---|---|---|
| Website | xenonlm.com, a Cloudflare Worker named `xenonlm` | Static site, strict security headers, `/geo` helper |
| AI server | Hugging Face Space `haythamuwu/nano` (public) | CPU inference with CTranslate2 int8, web-search loop |
| Accounts and chats | Supabase project "Xenon" | Row-level security on every table |
| Android app | Native Kotlin, version 2.9.2 (code 35) | On-device translation (ML Kit), HTML preview, in-app updates |
| Models | Private Hugging Face repo `haythamuwu/xenon-nano` | Root = 154M, `v2/` = archive, `v3/` = live 412M |

The live model shown to users is "Xenon-Nano" (id `xenon-nano-v3`, the 412M with a merged fine-tune).

## Request flow
Browser or app -> Supabase for sign-in -> Space API (`/chat`) with the user's access token -> Space checks the token, runs the model, optionally searches the web (Tavily), and saves the reply to Supabase through a server-only function.

## Source layout (planned for this repo)
`app/` Kotlin app, `website/` site and Cloudflare deploy, `backend/` Space server, `models/` training code, data builders and Kaggle kernels. Not yet imported here.

## Automation (exists in the owner's private repo, not yet here)
Three GitHub Actions: deploy site, deploy backend, build and sign the app. They need repository secrets for Cloudflare, Hugging Face and the app signing key.
