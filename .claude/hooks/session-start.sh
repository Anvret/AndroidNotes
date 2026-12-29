#!/usr/bin/env bash
# SessionStart hook: tells the agent where it is (role, branch, issue) and what the last session
# left, so it does not explore. Stdout is added to the session context. Keep it short.
cd "${CLAUDE_PROJECT_DIR:-.}" 2>/dev/null || exit 0
MEM="$HOME/ClaudeGithub/androidnotes/memory"
branch=$(git branch --show-current 2>/dev/null)

echo "[session] branch: ${branch:-detached} | dirty files: $(git status --porcelain 2>/dev/null | wc -l | tr -d ' ')"

# In a linked worktree the git dir differs from the common git dir.
if [ "$(git rev-parse --git-dir 2>/dev/null)" = "$(git rev-parse --git-common-dir 2>/dev/null)" ]; then
  echo "[session] main checkout: architecture or planning role only. Code goes in a worktree (AGENTS.md, Roles)."
  [ "$branch" != "main" ] && echo "[session] WARNING: the main checkout is not on main."
  for f in "$MEM"/handoff-*.md; do [ -f "$f" ] && echo "[session] handoff notes: $f"; done
  exit 0
fi

issue=$(printf '%s' "$branch" | sed -nE 's#^[a-z]+/([0-9]+)-.*#\1#p')
[ -z "$issue" ] && { echo "[session] worktree with no issue number in the branch name."; exit 0; }
echo "[session] build role, issue #$issue (gh issue view $issue if its content is not known)."
plan="$HOME/ClaudeGithub/androidnotes/issues/issue-$issue/plan.md"
[ -f "$plan" ] && echo "[session] plan: $plan ($(grep -m1 '^status:' "$plan"))"
if [ -f "$MEM/dec-$issue.md" ]; then
  echo "[session] decision log $MEM/dec-$issue.md:"
  awk '/^---$/ && n < 2 { n++; next } n >= 2' "$MEM/dec-$issue.md" | head -60
else
  echo "[session] no decision log yet for #$issue."
fi
exit 0
