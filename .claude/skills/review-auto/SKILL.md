---
name: review-auto
description: Runs a token-efficient /code-review of the current AndroidNotes branch, tuned to whether it is the first review of the branch or a follow-up after fixes (level, scope, prompt). Use whenever the user asks for a review of their branch or of their fixes ("review", "relis ma branche", "re-review après mes corrections", "/review-auto"), instead of running /code-review by hand several times.
---

# review-auto

Running /code-review several times per branch burns tokens: the default finding cap shows only
part of what the reviewer sees, and every run re-reviews code already reviewed. So: one uncapped
review of the whole branch, then follow-ups on what changed since the last review only.

Talk to the user in French. The prompt sent to /code-review is in English.

## 1. Gather the context (cheap shell calls only)

```bash
git branch --show-current
git rev-parse HEAD
git status --short
cat "$(git rev-parse --git-dir)/review-auto/$(git branch --show-current | tr '/' '_')" 2>/dev/null
```

- The issue number follows the type in the branch name (`feat/3-ink-canvas` → 3). No number, or
  `main`: tell the user and stop.
- The last command reads the marker saved after each review (the last reviewed SHA), inside `.git/`.
- When called by `forge-reviewer` with a scope, skip step 2: a range `base..HEAD` is a first review,
  `prev..HEAD` a follow-up from `prev`.

## 2. Ask which review this is

AskUserQuestion (header "Review"), in French:
- **Première review**: the whole branch against main. Recommended when there is no marker.
- **Review de suivi**: only what changed since the last review. Recommended when there is a marker
  (show its short SHA).

Follow-up with no marker: ask for the base SHA or offer a first review. Never guess a base.

## 3. Run /code-review

Skill tool, `skill: "code-review"`, `args` as below (`<N>` = issue, `<SHA>` = base). Always pass
`--max-findings all`.

### First review → `high --max-findings all` + this prompt

```text
Review the branch against main. Report only, do not edit any file. Report only what you checked in the code; label a doubt "to check".
Read issue #<N> (`gh issue view <N>`) and list each acceptance criterion as done, partial or missing, with file:line.
AGENTS.md is already in context: do not re-read it. Read only the docs/ARCHITECTURE.md sections and ADRs the change touches.
Beyond your usual bug, simplification and efficiency checks, check what is specific to this project:
- Scope: work the issue does not ask for; decisions not covered by docs/ or an ADR.
- Ink latency: on the touch → motion prediction → front-buffered rendering path, any allocation per event, I/O, lock, main-thread work that can wait, or Compose recomposition. The canvas is a View hosted with AndroidView.
- Data: ADR 0001 (UUIDs, immutable strokes, soft delete with deletedAt, createdAt/updatedAt/deviceId, page units, fractional ordering, one protobuf file per page with schemaVersion, content-addressed assets). A format change needs a migration and round-trip tests.
- Never lose ink: trace each finished stroke from pen up to disk. At every step walk the failure cases: app killed or process death mid-save, rotation, corrupted or missing file, full disk, huge page, double tap or repeated action. For each, state what the user sees. Ink that disappears, or an error the user never sees, is a finding.
- Layers: a screen talks only to its ViewModel; a ViewModel depends on repository interfaces, never on Room, files or another ViewModel; one uiState StateFlow.
- No network code, no INTERNET permission, no new dependency or manifest permission not agreed in the issue.
- Tests: missing tests for new logic or failure cases; flaky (Thread.sleep, real time without an injected clock, shared state); useless (tests the fake, no real assertion); duplicates; conventions (Fake<Name>Repository, <Thing>Test.kt).
- Docs: docs/ARCHITECTURE.md and KDoc must match the code; flag doc text the diff made false.
- Questions: for choices you doubt but cannot prove wrong, write a real question ("Was there a reason to…?") instead of a finding.
Output: findings ordered BLOCKER > MAJOR > MINOR > NIT, one line each: file:line — problem — scenario — fix. Then the trace table (stroke/data × failure case → what the user sees, OK or finding), the questions, the acceptance-criteria table and a verdict (ready or not).
```

### Follow-up → `medium --max-findings all` + this prompt

```text
Follow-up review. Review ONLY the changes since commit <SHA>: `git diff <SHA>` (committed and uncommitted). The rest of the branch was already reviewed; do not re-review or re-report it.
Report only, do not edit any file. Report only what you checked in the code.
Check that:
- each change fixes what it set out to fix and does not break the code around it (read only the callers and tests of the changed code);
- the ink path gained no allocation, I/O, lock or main-thread work per touch event;
- the data format still follows ADR 0001, and no finished stroke can be lost;
- new or changed tests are not flaky, useless or duplicates, and the changed logic is still tested;
- docs and KDoc touched or made false by these changes match the code.
Report BLOCKER and MAJOR findings in full; group MINOR and NIT in one short list at the end, or drop pure taste.
Output: one line per finding: file:line — problem — fix. Then the trace lines for the touched paths (failure case → what the user sees, OK or finding), and any real question. End with a verdict: ready, or what still blocks.
```

## 4. After the review
1. Save the reviewed commit for the next follow-up:
   ```bash
   d="$(git rev-parse --git-dir)/review-auto"; mkdir -p "$d"
   git rev-parse HEAD > "$d/$(git branch --show-current | tr '/' '_')"
   ```
   If there were uncommitted changes, say the marker points at HEAD, so they should be committed
   before the next follow-up.
2. Do not fix anything unless the user asks.
3. If the verdict is "ready" or only MINOR/NIT remain, say in one line that another review is
   unlikely to be worth the tokens.
