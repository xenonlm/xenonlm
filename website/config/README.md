# App config

`app-config.json` changes the Android app (2.11.0 and newer) and the web app without a new APK. Push it to `main`; the site deploy stamps it with a serial number and serves it at `xenonlm.com/app-config.json` over HTTPS. Phones apply it on their next launch.

The app ignores a file that is older than the one it already has, too big, or broken, and drops any field that fails its checks. It then keeps the last good copy, or its built-in text.

## Fields

- `strings`: rename any text. The key is the exact current English text, and the value is the new text. Placeholders such as `{n}` must match on both sides.
  `"Sign out": "Log out"`
- `flags`: turn features on or off. `min` and `max` are app version codes; `0` means no limit. Outside that range the app uses its built-in default.
  `"rating": {"on": false, "min": 0, "max": 0}`
  Known flags: `rating`, `dictation`, `web_search`, `commands`, `support`, `notify_offer` (all on by default), and `forgot_password` (off by default: turn it on only after custom SMTP and the `/app` redirect URL are set in Supabase Auth). `search` (off by default) makes the + menu's Web search a real switch on the app and the site; with it off, `web_search` only shows the dimmed placeholder. Even with `search` on, the switch dims by itself when the Space reports search can't run (Tavily key rejected or this month's free credits nearly used: see `/api/search` on the Space).
- `banner`: a dismissible notice above the message box. `url` is optional.
  `{"id": "jan-models", "text": "New models are coming in January.", "url": "https://xenonlm.com/"}`
  Use a new `id` to show it again to people who dismissed an older one.
- `min`: require an update. Phones below `code` see `text` with an Update button.
  `{"code": 60, "text": "Please update XenonLM to keep chatting."}`
- `commands`: replaces the slash command list. Each `action` is one of `export`, `clear`, `help`, `prompt` (sends `text` as a message) or `link` (opens `text`). `help` is always kept.
  `{"name": "joke", "hint": "Tell a short joke", "action": "prompt", "text": "Tell me a short joke"}`
- `links`: extra rows under "More" in Settings.
  `{"label": "Support Xenon", "url": "https://ko-fi.com/haytham_idk"}`

- `reply`: the row under Xenon's replies, and the line below it.
  `{"actions": [{"id": "copy"}, {"id": "up"}, {"id": "down"}, {"id": "redo", "label": "Try again"}], "note": {"on": true, "text": "Xenon will get things wrong. Check what it says.", "where": "last"}}`
  Action ids: `stats` (tokens and speed), `copy`, `up`, `down` (rating), `redo` (last reply only), `download` (HTML pages only). The list sets the order; a missing id is hidden. Each can have `label`, `on`, `min` and `max`. The web app has `stats`, `copy` and `redo` only. `where` is `last` or `all`.
- `md`: how replies are formatted. Turn parts on or off: `bold`, `italic`, `code` (inline), `blocks` (``` blocks), `sources`. Styles: `color` is `text`, `muted` or `faint` for `bold`, `italic`, `code` and `link` (the source underline); `code.size` is 0.8 to 1.2 of the text size.
  `{"italic": true, "styles": {"bold": {"color": "text"}, "code": {"size": 0.92}}}`
  Headings and lists are not supported by the renderer yet, so they cannot be switched on here.
- `fonts`: `reply`, `ui` and `code`, each `{"family": "Inter", "size": 16, "weight": 400}`. `size` is 13 to 20 (code 11 to 18) and only applies to `reply` and `code`; `weight` 300 to 700 only to `reply` and `code`. Android uses its own families (`sans-serif`, `serif`, `monospace`, `sans-serif-condensed`, ...) at once, and downloads any Google Fonts family in the background through Google Play services, using it from the next launch; if that fails it keeps the current font. The web app does not download fonts; it uses the family only if the device has it.
- `age`: the age check. `{"on": true, "min": 18, "text": "I'm {age} or older"}`. `min` is 13 to 21. Raising `min` asks everyone again. The answer is saved in the account's own metadata (`age_confirmed`, `age_min`, `age_confirmed_at`): it is the user's own statement and nothing on the server trusts it.

Links must be `https://` on xenonlm.com or ko-fi.com. Text is plain: no HTML, and no control or direction-override characters. The `banner`, `min` and `reply.note` texts may use `*italic*`, `**bold**` and `[label](https://xenonlm.com/...)` links; anything else stays plain.

## Limits

Brand-new screens, features, icons or Android permissions still need an APK. They can ship turned off behind a flag, then be switched on here. Versions 2.10.15 and older do not read this file.
