---
name: handoff
description: Ends an AndroidNotes work session by writing what the next session needs to resume without exploring (decision log + handoff note). Use when the user ends a session, says "on s'arrête", "handoff", "je ferme", or before /clear on an unfinished task.
---

# handoff

Goal: the next session reads ~20 lines and resumes. Write for a machine: fragments, no prose,
English. Talk to the user in French.

## 1. Find the issue
`git branch --show-current` → the number after the type (`feat/3-ink-canvas` → 3). No issue
(main checkout, architecture or planning session): write the note in
`~/ClaudeGithub/androidnotes/memory/handoff-<role>.md` instead, same format, and skip `dec-` lines.

## 2. Update the decision log
File `~/ClaudeGithub/androidnotes/memory/dec-<n>.md` (create it with memory frontmatter and an index
line in `MEMORY.md` if missing). Add every choice of this session not already there, as
`<area>: <choice> ← <why> [me|you|doc] <file/symbol>`, and an `open:` line per unanswered question.
Do not repeat what the code, the plan or the docs already say.

## 3. Rewrite the handoff section
At the end of the same file, **replace** (never append to) the `## Handoff` section:

```markdown
## Handoff (<date>, <branch>, <HEAD short sha>)
done: <steps finished, plan step numbers if any>
next: <the very next action, concrete: file + what>
state: <uncommitted changes? build OK/KO? tested on the tablet?>
traps: <what cost time this session and must not be redone: a dead end, a misleading API, a flaky command>
```

## 4. Save
- Commit the memory files in `~/ClaudeGithub` (Conventional Commits, `docs: hand off issue <n>`).
  Do not push.
- Do not commit the project code unless the user's message says so. If code is uncommitted, say it
  in `state:` and to the user.
- Tell the user in two lines what is saved and what the next session starts with.
