# XenonLM project rules

These rules override defaults. Read them before every task.

## Git
- Work on `main` only. No other branches.
- Commit and push to `main` freely, without asking. Still scan the diff first: no secrets, UUIDs, keystores, chats, weights or APKs.
- The only action that needs the owner's approval first is spending Modal credit.
- Never open a pull request unless asked.
- Never commit credentials, keystores, private data, personal chats (`mine_*.jsonl`), model weights or the APK.

## Identifiers
- Never use or write UUIDs anywhere: code, schemas, URLs, commits, GitHub, or chat replies. Use short readable identifiers (sequential integers or compact random strings).
- Only exception: Supabase's own built-in ids (`auth.users.id`). They cannot change. Do not expose them in the interface.

## Repository
- Clean, easy to navigate and free of secrets. Folders: `app/`, `website/`, `backend/`, `models/`.
- Credentials, keystores, tokens, private data and large binaries stay out. Keep `.gitignore` strict.

## Scope
- The project is the two from-scratch Xenon-Nano models: 154M (153,937,280 params) and 412M (411,894,784 params, live fine-tune v3).
- The retired Qwen-based Xenon and Xenon Lite tiers are out of scope.

## Code quality (all four are mandatory)
1. Optimized for older devices: small payloads, low memory, no needless work.
2. Hard to attack: parameterized queries only, row-level security on every table, no user sees another user's data, validate all input, least privilege.
3. One design language: no reused one-to-one icons, no afterthought interfaces.
4. No oversights: plan fully before coding, test what is built, end code changes with a line starting "Security/perf check:".

## Training
- Modal is for base-model pretraining only, and only after the owner approves the spend. Everything else runs on Kaggle (free).
- Before any fine-tune, read real training rows per category and run the copy check on unseen wordings.
- Never read or print the owner's chat data. Scripts may count, convert or train on it.

## 15-minute task report
- Any task the owner gives directly that runs over 15 minutes: when it ends (finished, failed or blocked), message the main chat with the task name, the result in one or two lines, how long it took, and anything the owner must do. Under 15 minutes: nothing.
- Tasks sent by the main chat already report back: no second message.
- Reach it each time with resolve_project_session (project "Claude"), then send_message with that session_id and session_title "Claude". Its id changes.
- `.claude/hooks/task_timer.sh` (UserPromptSubmit + Stop hooks) stamps the start and reminds at the end.

## Communication
- Short answers (about 45 words preferred), senior quality, no emojis, no slang, varied wording.
- Give an educated guess backed by a test or web search, without being asked.
- Times in 12-hour AM/PM, GMT+4.
