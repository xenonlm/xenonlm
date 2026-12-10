# Models

Last verified: 2026-12-10

## Specifications
| | Nano 154M | Nano 412M |
|---|---|---|
| Parameters | 153,937,280 | 411,894,784 |
| Layers, width | 14, 896 | 32, 1024 |
| Attention | 14 heads, 7 KV heads | 16 heads, 8 KV heads |
| Feed-forward | 2432 | 2832 |
| Vocabulary, embeddings | 32,000, tied | 32,000, tied |
| Context | 1024 | 512 |
| Pretraining data | FineWeb-Edu, about 3.9B tokens (25 per parameter) | 75% English dialog, 25% FineWeb-Edu, about 6.46B tokens (15.7 per parameter) |
| Compute | Modal, 8 H100 GPUs, about 25 minutes, about $13 | Modal, 1 B200, about 302k tokens/s, about $29 |
| Final validation loss | 3.04 | 3.0784 |

The two validation losses use different validation sets and cannot be compared. The planned context extension to 2048 for the end of the 412M run was not executed.

## Chat models
- 154M: full fine-tunes (nano-chat, foxy-chat), roughly 2.4k Haiku-written chats each. Still loaded in the Space.
- 412M v2: LoRA rank 64 on 14.4k rows (archived; figure from the owner's earlier session, not checkable in this repo).
- 412M v3 (live): LoRA rank 64 merged, round 2, 12,481 training rows (same source, not checkable in this repo). Includes real Tavily search rows. Converted to CTranslate2 on Kaggle.

## Pretraining data note
The 412M base saw 83 of the owner's own cleaned chats (names and locations removed), twice, by the owner's choice. Never read or print them; never commit them.

## Known weaknesses of v3
Multi-digit math, unseen games (dead buttons; only the guess-number and math-quiz games work), copying old training rows, searching only when told to, 512-token context.

## Evaluation
No formal benchmarks were ever run. Existing checks are 42 hand prompts (`backend/tools/eval_prompts.json`) and a copy check. Closing this gap is an open item.
