---
name: new-issue
description: Creates the GitHub issue for a feature or task of AndroidNotes once the user and Claude agree on what to do, with its "Week <N>" milestone. Use when the user asks for a new feature or task, after the discussion, before any code.
argument-hint: <short description of the task>
---

# new-issue

## 1. Agree first
Discuss the task with the user until the scope is clear. Do not create anything before the user
agrees on the draft (step 3). Answer in French; the issue itself is in English.

## 2. Draft the issue
Read `AGENTS.md` (already in context) and only the docs sections the task touches. Check open issues
for duplicates: `gh issue list --state open --limit 50 --json number,title,milestone`.

```markdown
Title: <type>: <imperative subject>        (feat | fix | refactor | test | docs | build | chore)

## Goal
<1–3 sentences: what the user gets>

## Acceptance criteria
- [ ] <observable behaviour, testable>

## Notes
<constraints, ADRs or docs sections involved, dependencies (#N), out of scope>
```

Week: week 1 = Monday 2026-12-28. Current week = `floor((today − 2026-12-28) / 7) + 1`. Ask the user
which week they will do it, proposing the current one.

## 3. Get the OK
Show the title, body and week, in one message. Wait for an explicit OK ("ok", "go", "crée-la").
Apply changes and show again if asked.

## 4. Create it
- If the milestone is missing, create it:
  `gh api repos/Anvret/AndroidNotes/milestones -f title="Week <N>" -f due_on="<sunday of week N>T23:59:59Z"`
  (list them first: `gh api repos/Anvret/AndroidNotes/milestones --jq '.[].title'`).
- `gh issue create --repo Anvret/AndroidNotes --title "<title>" --milestone "Week <N>" --body-file <tmp file>`
  The body ends with `🤖 Co-authored by [Claude Code](https://claude.com/claude-code)`.
- Give the user the issue number and link, then suggest `/plan-issue <N>` for a non-trivial task.
