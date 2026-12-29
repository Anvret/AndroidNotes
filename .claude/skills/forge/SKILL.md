---
name: forge
description: Codes an AndroidNotes issue from its validated plan with a loop of 4 separate subagents (builder, reviewer, verifier, triager), 5 iterations at most, then rewrites the commits and stores the report in memory. Run by hand after /plan-issue.
argument-hint: <issue number>
disable-model-invocation: true
---

# forge

Issue: **#$ARGUMENTS**. If no number is given, ask for it and stop. Talk to the user in French;
files and agent prompts are in English.

You are the **orchestrator**. You do not code or review: you launch the agents, check their guards
and keep the state. Do not read reports in full unless a step says so: agents return one line.

## Fixed rules
- Follow `CLAUDE.local.md` for commits, branches and the memory repo.
- **No push anywhere** unless the user gives a direct OK. GitHub is read-only, except the
  `in-progress` and `blocked` labels of this issue, set with `bash scripts/issue-label.sh`.
- **Only `forge-builder` changes the code.**
- Do not run the tests: the user runs them (and checks ink on the tablet) outside this skill.
- 5 iterations at most **in total**, resumes included.

## Locations
- `MEM` = `~/ClaudeGithub`; issue folder `MEM/androidnotes/issues/issue-<n>/`.
- `WORK` = `~/.forge-work/androidnotes/issue-<n>/`, local, outside both repos. Nothing is written
  to `MEM` during the loop.

```
WORK/
  state.md       iteration, status, commits, builder agent ID, questions/answers
  registry.md    bug registry (stable IDs), kept by the triager
  closed.md      accepted plan deviations + "won't fix" points, no justification, kept by the triager
  decisions.md   builder's log
  iter-<i>/review.md · verification.md · triage.md
```

## Start
1. Read the header of `MEM/.../issue-<n>/plan.md`. If missing or not `status: validated`, stop:
   "run `/plan-issue <n>` and validate the plan first". If the plan touches UI and its `## Figma` or
   `## UI states` sections are missing or say "not concerned", stop too.
2. If `WORK/state.md` says `status: done`: say the issue is already done and stop.
3. **Go to the issue's worktree** (AGENTS.md, Roles). No code is ever written in the main checkout,
   but the skill can be started from it:
   - Already in the worktree of issue `<n>`: stay. In another issue's worktree: stop and say so.
   - If the issue has the `in-progress` label and no `WORK/state.md` exists here, another agent
     owns it: stop, create nothing.
   - In the main checkout: look for `.claude/worktrees/<n>-*` in `git worktree list`. If missing,
     create it with `git worktree add .claude/worktrees/<n>-<slug> -b <type>/<n>-<slug> main`
     (without `-b` if the branch exists). Then enter it with the `EnterWorktree` tool, `path` =
     that folder (not `name`, which would pick another branch and base).
   - Check that `git rev-parse --show-toplevel` is the worktree and that the branch is the issue's.
     Otherwise stop. Never continue in the main checkout.
   - If `local.properties` is missing there, create it with one line,
     `sdk.dir=<LOCALAPPDATA with forward slashes>/Android/Sdk`. Never read or overwrite an existing
     one.
   - Give every agent the absolute path of the worktree and tell it to work only there.
4. If `WORK/state.md` exists:
   - `status: paused`: **resume**. Get the user's answers to the blocking questions (ask them if
     they are not in the conversation), store them in `state.md`, check `HEAD` = `last_commit` and a
     clean tree (else ask), then continue at `iteration + 1` with a **new** builder (mode `resume`).
5. Otherwise, **fresh start**:
   - Add the `in-progress` label.
   - `git status --porcelain` must be empty; else stop and list the files. Never stash.
   - Create `WORK`, empty `registry.md` and `closed.md`, and `state.md`:
     ```
     issue: <n>
     status: running
     branch: <branch>
     base_commit: <HEAD sha>
     last_commit: <HEAD sha>
     iteration: 0
     builder_agent_id:
     blocking_questions: []
     answers: []
     ```

## Loop, for i = iteration+1 … 5
Update `state.md` (`iteration`, `last_commit`) after each step.

### a. Builder (`forge-builder`)
- **i = 1**: mode `build`, plan path, `WORK`, iteration. Store its agent ID in `state.md`.
- **i ≥ 2 in the same session**: **continue the same agent** (SendMessage to `builder_agent_id`)
  with mode `fix`, `WORK/iter-<i-1>/triage.md` and the iteration. If impossible, a new agent in
  mode `resume`.
- **After a pause**: new agent, mode `resume`, plus the user's answers.
- It returns one line: commit SHA, OK/KO for the build and ktfmt. KO after its attempts: stop
  (status `paused`, blocking question "the build fails").
- Set `prev = last_commit`, then `last_commit = <new sha>`.

### b. Reviewer (`forge-reviewer`)
Pass only: the plan path, `closed.md`, the **scope** (i = 1 or final full review:
`base_commit..HEAD`; i ≥ 2: `prev..HEAD` plus files that directly depend on the changed ones), the
iteration and the output file `WORK/iter-<i>/review.md`. **Never** `decisions.md`, the registry or
earlier reports.

### c. Verifier (`forge-verifier`)
Pass only the plan path, `WORK/iter-<i>/review.md` and the output `verification.md`.

### d. Triager (`forge-triager`)
Pass the plan path, `verification.md`, `registry.md`, `closed.md`, the iteration, the output
`triage.md` and the user's answers if any.

### Integrity guard, after **each** of b, c, d
`git status --porcelain` must be empty and `HEAD` = `last_commit`. Otherwise **stop everything**:
status `paused`, blocking question "agent X changed the code", with the files. Restore nothing.

### Stop conditions (in this order)
1. Reviewer returns **0 points**: after a full review → **End: done**; after a partial review → next
   iteration is a **final full review** (no builder), then verifier and triager as usual (it counts).
2. Verifier rejects **all** points: skip the triager → **End: done**.
3. Triager reports a **blocking** point or a **repeated bug**: if fixable points remain, one last
   builder pass in mode `partial`; store the questions in `state.md` → **End: paused**.
4. Nothing left to fix → **End: done**.
5. i = 5: last builder pass in mode `fix` → **End: done**; say these fixes were not reviewed.
6. Otherwise next iteration.

## End: done
1. Create the local backup branch `forge-backup/issue-<n>` on `HEAD`.
2. Builder in mode `rewrite`: `git reset --soft <base_commit>`, then clean commits of the final
   state only, split by the plan's steps, following `CLAUDE.local.md`.
3. Check yourself: `git diff forge-backup/issue-<n> HEAD` is **empty**; build and ktfmt pass. On
   failure: `git reset --hard forge-backup/issue-<n>` and report it.
4. Keep the backup branch (the user deletes it). Set `status: done`.

## End: paused
Set `status: paused` and add the `blocked` label. Do **not** rewrite history.

## Report in memory (both cases, just before stopping)
The skill's **only** write to `MEM`:
1. Write `MEM/.../issue-<n>/forge-report.md` (append a dated section if it exists): status,
   iterations and stop reason; the full bug registry; plan deviations and builder decisions
   (summary of `decisions.md`); decisions taken on non-blocking points; blocking questions;
   unreviewed fixes; out-of-scope ideas for other issues; **what to check on the tablet** (ink
   latency, the failure cases of the plan).
2. Commit it in `MEM`. Do not push: ask the user in one line.

## Final message to the user (in French, short)
Status; bugs found and fixed; non-blocking decisions (one line each); blocking questions if paused;
report path; "run the tests, then check on the tablet". If paused, end with: "answer the questions,
then run `/forge <n>` again".
