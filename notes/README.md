# Notes index

Working notes for the XenonLM project. Read these before starting any task. Rules live in `../CLAUDE.md`.

| File | Contents |
|---|---|
| `project-state.md` | What Xenon is, what is live, how the parts connect |
| `models.md` | The two Nano models: architecture, data, compute, losses, weak spots |
| `infrastructure.md` | Hosting, deploy flows, Supabase layout, Kaggle and Hugging Face inventory |
| `open-items.md` | Prioritized to-do list, known risks and decisions waiting on the owner |

## Maintenance (every 5 days)
A scheduled session starts a Haiku agent that:
1. Reads every file here and checks each claim against the repo and the live services (read-only).
2. Rewrites outdated lines and updates the "Last verified" date at the top of each file.
3. Lists what changed in its final report.

## Content rules
- No secrets, tokens, keys, keystore details or private data.
- No UUIDs. Supabase's built-in ids are not recorded.
- Facts only. Mark anything unverified as unverified.
