#!/usr/bin/env bash
# One-screen overview of the parallel work: worktrees, claimed issues, open PRs, questions waiting
# for the owner. Usage: bash scripts/status.sh
cd "$(dirname "$0")/.."
MEM="$HOME/ClaudeGithub/androidnotes/memory"
REPO=Anvret/AndroidNotes

echo "== Worktrees"
git worktree list

echo "== Issues in progress / blocked"
gh issue list --repo $REPO --state open --label in-progress --json number,title,milestone \
  --jq '.[] | "#\(.number) \(.title) [\(.milestone.title // "no week")]"'
gh issue list --repo $REPO --state open --label blocked --json number,title \
  --jq '.[] | "BLOCKED #\(.number) \(.title)"'

echo "== Open PRs"
gh pr list --repo $REPO --state open --json number,title,headRefName,statusCheckRollup \
  --jq '.[] | "#\(.number) \(.title) (\(.headRefName)) CI: \([.statusCheckRollup[]?.conclusion] | unique | join(",") | if . == "" then "pending" else . end)"'

echo "== Questions waiting for you"
grep -H "^open:" "$MEM"/dec-*.md 2>/dev/null | sed "s#^$MEM/##" || true

echo "== Handoff notes"
for f in "$MEM"/dec-*.md "$MEM"/handoff-*.md; do
  [ -f "$f" ] || continue
  h=$(grep -m1 "^## Handoff" "$f" || true)
  [ -n "$h" ] && echo "$(basename "$f"): ${h#\#\# Handoff } | $(grep -m1 '^next:' "$f")"
done
exit 0
