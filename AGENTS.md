# AGENTS.md

Durable rules for any AI agent (and human) working in this repository. Read this before acting.

## The app

**AndroidNotes** is a native Android handwriting notes app, in the spirit of GoodNotes (whose
Android version is a laggy web app). Solo personal project, sideloaded with adb, no Play Store.

- Target device: Lenovo Idea Tab (MediaTek, 90 Hz screen, Lenovo Tab Pen stylus).
- Kotlin, Jetpack Compose, Material 3.
- **Top priority: minimal ink latency.** Ink uses `androidx.graphics` front-buffered rendering,
  `androidx.ink` and `androidx.input` motion prediction.
- **V1 is 100% local**: no account, no server, no network. A Google Drive sync comes after v1, so
  the data format must already allow it (see `docs/adr/0001-sync-ready-data-format.md`).

## Docs (read on demand, not all at once)

- `docs/ARCHITECTURE.md`: modules, layers, data model, ink pipeline. Source of truth for the
  architecture. Read the sections your task touches before coding.
- `docs/mvp.md`: what v1 contains. Anything not listed there is out of v1.
- `docs/v2.md`: what v2 adds, with ADR 0004 to 0007. No v2 code before v1 is merged.
- `docs/adr/`: one file per decision (context, choice, why). Never go against an ADR without asking.
- Figma mockups: https://www.figma.com/design/66T5c0qlaUj3wyLyQNoDyI/AndroidNotes. Read the frames
  of a screen before coding it. They show the **long-term goal, not v1**: build
  only what `docs/mvp.md` lists, and where the two differ, `docs/mvp.md` wins.
- Issues: GitHub Issues of `Anvret/AndroidNotes` (`gh issue view <N>`). Each issue has a
  `Week <N>` milestone.

## Rules for agents

1. **Do not make design or technical decisions on your own.** If what you need is not in `docs/`
   or the issue, or they are ambiguous, stop and ask. A decision you had to make anyway goes in the
   issue's decision log (see your local instructions) so the next session does not undo it.
2. **One issue = one branch = one bounded change.** Stay inside the issue's scope; write ideas for
   other work down instead of doing them.
3. **If the architecture changes**, update `docs/ARCHITECTURE.md` (and add an ADR for a lasting
   decision) in the same branch as the code.

## Roles and parallel work

Several agents work at the same time. Each session has **one role** and writes only its files.
Name the session after its role (`/rename architecture`, `/rename build-3`) so others can message it.

| Role | Writes | Where |
| --- | --- | --- |
| architecture | `docs/ARCHITECTURE.md`, `docs/adr/`, `AGENTS.md`, `.claude/` | main checkout, on `main` |
| planning | GitHub issues (skill `new-issue`), milestones | main checkout, read-only on files |
| build | the code of **one** issue (`/forge` or by hand) | its own worktree |

- **One worktree per issue.** Code is never written in the main checkout. Start a build session in
  `.claude/worktrees/<n>-<slug>` on branch `<type>/<n>-<slug>`:
  `git worktree add .claude/worktrees/<n>-<slug> -b <type>/<n>-<slug> main`, then open Claude
  Code in that folder.
- **Claim the issue** when you start it: label `in-progress` (`bash scripts/issue-label.sh <n> add in-progress`).
  An issue already `in-progress` belongs to another agent: do not touch it. Waiting on a question:
  add `blocked`. Remove both when the PR is opened.
- **One PR per issue**, merged by the owner only. Never commit to `main` from a build session.
- A build agent that finds a problem outside its role (architecture, another issue) does not fix
  it: it writes an `open:` line in its decision log and tells the owner.
- End every session with the skill `handoff`, so the next one resumes without exploring. After the
  PR is merged, the owner runs `/finish-issue <n>`.
- Test on the tablet with the skill `device`, never with hand-written adb or logcat commands.

## Rules that must never be broken

- **Nothing slows the ink path.** On the stroke path (touch event → prediction → front buffer):
  no allocation per event, no I/O, no lock, no Compose recomposition, no work on the main thread
  that can wait. Saving happens off the main thread, after the stroke ends.
- **No network code in v1**: no Google Drive, no analytics, no crash reporter, no INTERNET
  permission.
- **The data format follows ADR 0001**: UUIDs, immutable strokes, soft delete, timestamps, page
  units, fractional ordering, one protobuf file per page with a `schemaVersion`. A format change
  comes with a migration.
- **Never lose ink**: a finished stroke is on disk within a second (`docs/mvp.md`), and a crash
  never damages what is already saved (`docs/adr/0002-page-journal.md`).

## Architecture rules

- **MVVM.** A screen (Compose) talks only to its ViewModel; a ViewModel depends on repository
  interfaces, never on Room, files or another ViewModel.
- **UI state**: one `uiState: StateFlow<…UiState>` per ViewModel, collected with
  `collectAsStateWithLifecycle()`. User actions are method calls.
- **The ink canvas is a View, not a composable** (front-buffered rendering needs a SurfaceView),
  hosted in Compose with `AndroidView`. It stays out of the recomposition path.
- **Coroutines**: repositories expose `suspend` functions and `Flow`; ViewModels use
  `viewModelScope`; disk work runs on `Dispatchers.IO`.
- **Dependency injection by constructor**, with production defaults. No DI framework.
- User-facing text goes in `strings.xml`, dimensions in `dimens.xml`.
- Do not edit generated code.

## Commands

Always filter Gradle output, never read it raw:

- Build: `./gradlew assembleDebug -q 2>&1 | grep -E "^e:|error:|FAILED|What went wrong" | head -40`
- Unit tests: `./gradlew testDebugUnitTest -q 2>&1 | grep -E "FAILED|Test.*>|What went wrong" | head -40`
- Run on the tablet: skill `device` (`bash scripts/device.sh run`).

## Definition of done

- The change meets the acceptance criteria of its issue.
- New logic comes with tests; it builds and the unit tests pass.
- For ink changes: checked on the tablet (latency is judged on the real device, not the emulator).
- `docs/ARCHITECTURE.md` still matches the code.

## Tests

- Unit tests in `app/src/test`, instrumented and Compose tests in `app/src/androidTest`; mirror
  the source package, name the file `<Thing>Test.kt`.
- Each test checks one behaviour no other test covers. Test failure cases (corrupted file, missing
  page, full disk), not only the main path. A bug fix comes with a regression test.
- ViewModel tests use fakes (`Fake<Name>Repository`) implementing the repository interface, not mocks.
- Serialization and migrations of the data format are always tested (round trip + old versions).

## How to work

- Branch names: `<type>/<issue>-<short-description>`, e.g. `feat/3-ink-canvas`.
- Conventional Commits (`feat:`, `fix:`, `test:`, `docs:`, `refactor:`, `build:`, `chore:`),
  imperative subject under 52 characters, unique in the history.
- Stage only the files you changed; never `git add .` or `git add -A`.
- Everything written is in English: code, comments, docs, issues, commits, PRs.

## Never do, ask first

- **Never** commit `local.properties`, keystores or secrets. **Never** push without the owner's
  direct OK.
- **Never** disable tests or lint, or use `--no-verify`, to get green.
- **Ask first** before adding or upgrading a dependency, changing the data format, or adding a
  permission to the manifest.
