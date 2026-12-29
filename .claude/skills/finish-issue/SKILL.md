---
name: finish-issue
description: Cleans up after an AndroidNotes issue's PR is merged (worktree, branches, labels, decision log turned into docs). Run by hand from the main checkout with the issue number.
argument-hint: <issue number>
disable-model-invocation: true
---

# finish-issue

Issue: **#$ARGUMENTS**. If no number is given, ask for it and stop. Talk to the user in French; docs
are in English. Run from the main checkout (architecture role).

## 1. Check it is really done
- `gh pr list --repo Anvret/AndroidNotes --state merged --search "<n> in:title,body" --json number,title,headRefName`
  and `gh issue view <n> --json state,title`.
- No merged PR for the issue: stop and say so. Never clean up unmerged work.
- `git -C .claude/worktrees/<n>-* status --porcelain` must be empty. Otherwise stop and list the
  files: they would be lost.

## 2. Keep what lasts
Read `~/ClaudeGithub/androidnotes/memory/dec-<n>.md`. For each line, decide:
- a lasting architecture or data choice → a new ADR in `docs/adr/` or a section of
  `docs/ARCHITECTURE.md` (check it is not already there);
- a project rule for every agent → propose a line for `AGENTS.md`;
- a trap worth remembering (misleading API, device quirk) → a memory file in
  `~/ClaudeGithub/androidnotes/memory/`;
- everything else (choices visible in the code, session details) → dropped.
Show the user what goes where, in a short list, and wait for their OK. An `open:` line still
unanswered: ask it now, it does not get dropped silently.

## 3. Clean up (after the OK)
- `git worktree remove .claude/worktrees/<n>-<slug>`, then `git branch -d <branch>` (lowercase
  `-d`: it refuses an unmerged branch). A squash-merged PR makes `-d` refuse too: since step 1
  proved the PR is merged, show the user and use `-D` only after their OK.
- Also delete `forge-backup/issue-<n>` if it exists (ask first: it is the user's safety copy).
- `bash scripts/issue-label.sh <n> remove in-progress` and the same for `blocked`.
- Delete `dec-<n>.md` and its line in `MEMORY.md`; delete `~/.forge-work/androidnotes/issue-<n>/`.
- `git pull` on `main` in the main checkout.

## 4. Save
- Commit `~/ClaudeGithub` (`docs: close issue <n>`). Do not push.
- The doc changes in AndroidNotes stay uncommitted unless the user's message says to commit.
- Tell the user in three lines: what was kept and where, what was deleted, what is left to commit.
