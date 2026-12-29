#!/usr/bin/env bash
# Sets or removes a status label on an issue. Only the status labels are allowed, so agents can
# run it without asking (see .claude/settings.json).
# Usage: bash scripts/issue-label.sh <issue> <add|remove> <in-progress|blocked>
set -euo pipefail
issue="${1:?issue number}"; action="${2:?add or remove}"; label="${3:?label}"
[[ "$issue" =~ ^[0-9]+$ ]] || { echo "Issue must be a number."; exit 1; }
case "$label" in in-progress|blocked) ;; *) echo "Only in-progress or blocked."; exit 1 ;; esac
case "$action" in
  add) gh issue edit "$issue" --repo Anvret/AndroidNotes --add-label "$label" >/dev/null ;;
  remove) gh issue edit "$issue" --repo Anvret/AndroidNotes --remove-label "$label" >/dev/null ;;
  *) echo "Action must be add or remove."; exit 1 ;;
esac
echo "#$issue: $action $label"
