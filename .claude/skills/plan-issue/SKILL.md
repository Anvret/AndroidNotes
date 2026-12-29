---
name: plan-issue
description: Writes the implementation plan of an AndroidNotes GitHub issue and gets it validated (reads the issue, dependencies with the week's issues, merge with an existing plan). Run by hand with an issue number, before /forge.
argument-hint: <issue number>
disable-model-invocation: true
---

# plan-issue

Issue: **#$ARGUMENTS**. If no number is given, ask for it and stop. Talk to the user in French; the
plan is in English.

## Fixed rules
- Follow `CLAUDE.local.md` (memory repo, commits, push only with the user's OK).
- GitHub is read-only here. Do not touch the project code.

## Locations
- `MEM` = `~/ClaudeGithub`. Issue folder: `MEM/androidnotes/issues/issue-<n>/`.
- `DRAFT` = `~/.forge-work/androidnotes/issue-<n>/plan-draft.md`: local draft, outside both repos.

## Draft saving
- Write `DRAFT` as soon as the plan exists (before showing it), and rewrite it after every answer
  of the user that changes it.
- It ends with a `## Session` section: questions asked, answers received, questions still open,
  so a new session can resume without asking again.

## Steps

### 1. Resume or start
If `DRAFT` exists, say so (date, open questions) and ask: resume or start over. When resuming, never
ask again a question answered in `## Session`. Never delete it without the user's OK.

### 2. Read the issue
Unless it is already in the conversation: `gh issue view <n> --comments`. Read
`MEM/androidnotes/memory/dec-<n>.md` if it exists.

### 3. Dependencies with the week's issues
- Light list of the issue's milestone: `gh issue list --milestone "Week <N>" --state all --json number,title,state`.
  Read in full only the issues that look related.
- Name the issues that block #<n> or that it blocks, those touching the same files or modules, and
  shared pieces (data model, interfaces, components) another issue is changing.

### 4. Write the plan
Explore only the code and docs sections needed, then write:

```markdown
---
issue: <n>
status: draft
updated: <date>
---
# Plan — #<n> <title>

## Goal
## Dependencies
## Files (created / modified)
## Docs to update
- docs/ARCHITECTURE.md: yes, what / no, why
- new ADR: yes, which decision / no
- AGENTS.md: yes, what / no, why
## Ink latency (ink path touched? if not, "not concerned")
What runs per touch event, on which thread, what allocates; how latency is checked on the tablet.
## Data format (data touched? if not, "not concerned")
Compliance with ADR 0001; schemaVersion change and migration; serialization tests.
## Figma (UI issue only, else "not concerned")
Frames read (name + link), then element by element: shape, size, colors, alignment, icons, exact
texts. The forge builder has no Figma access: it only knows this description.
## UI states (UI issue only, else "not concerned")
| State | What is shown | Figma frame | Test |
| --- | --- | --- | --- |
## Failure cases
App killed mid-save, corrupted or missing file, full disk, huge page: what the user sees.
## Steps
1. … (one logical unit each: they become the final commits)
## Design decisions
## Risks
## Out of scope
```

UI issue: read every Figma frame involved (Figma MCP if available, otherwise ask the user for
screenshots) before writing. A state with no frame is a question for the user, never a silent choice.

### 5. Merge with an existing plan
If `issue-<n>/plan.md` already exists in `MEM`, compare point by point, merge the best of both, and
add `## Changes from the previous plan`.

### 6. Validation
- Show the plan and wait. Apply changes, rewrite `DRAFT`, show again.
- **Only after an explicit OK**: set `status: validated`, write `MEM/androidnotes/issues/issue-<n>/plan.md`
  without `## Session`, commit it in `MEM` (Conventional Commits), then delete `DRAFT`.
- Ask in one line whether to push `MEM`; push only on the user's OK.
- A changed validated plan goes back to `status: draft` until a new OK.

End by saying the user can run `/forge <n>`.
