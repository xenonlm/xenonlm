#!/bin/sh
# 15-minute task report. "start" (UserPromptSubmit) stamps the time a task began.
# "stop" (Stop) checks how long it ran: past 15 minutes it blocks the stop once and reminds Claude to send the report.
D="${CLAUDE_PROJECT_DIR:-.}/.claude/.timer"; mkdir -p "$D"; now=$(date +%s)
case "$1" in
  start) echo "$now" > "$D/start"; rm -f "$D/reminded"; exit 0 ;;
  stop)
    [ -f "$D/start" ] || exit 0
    [ -f "$D/reminded" ] && { rm -f "$D/start" "$D/reminded"; exit 0; }
    s=$(cat "$D/start" 2>/dev/null); case "$s" in ''|*[!0-9]*) rm -f "$D/start"; exit 0 ;; esac
    m=$(( (now - s) / 60 ))
    if [ "$m" -ge 15 ]; then
      touch "$D/reminded"
      printf '{"decision":"block","reason":"This task ran %s minutes (over 15). If the owner gave it to you directly and it was not sent by the main chat (those already report back), send the 15-minute report now: resolve_project_session with project \\"Claude\\", then send_message to that session_id with session_title \\"Claude\\": task name, result in one or two lines, %s minutes, and anything the owner must do. Then stop."}\n' "$m" "$m"
      exit 0
    fi
    rm -f "$D/start"; exit 0 ;;
esac
exit 0
