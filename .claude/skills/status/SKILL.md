---
name: status
description: Shows the owner where the parallel AndroidNotes work stands (worktrees, claimed and blocked issues, open PRs and their CI, questions waiting for an answer, last handoffs). Use when the user asks "où on en est", "status", "qui fait quoi", or before starting a new agent.
---

# status

1. Run `bash scripts/status.sh` (one call, no other command).
2. Summarize in French, in at most 10 lines:
   - what each agent is doing (issue, branch, next step from its handoff);
   - **what needs the user**, first: questions waiting (`open:` lines), `blocked` issues, PRs ready
     to merge (CI green), failing CI;
   - anomalies: a worktree with no `in-progress` issue (forgotten), an `in-progress` issue with no
     worktree (abandoned agent), a merged branch still in the worktrees (`/finish-issue <n>`).
3. Do not read the decision logs or the code beyond what the script printed.
