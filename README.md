# AndroidNotes

A native Android app for handwritten notes, built for low-latency stylus ink. Inspired by
GoodNotes, whose Android version is a web app that lags under the pen.

> **Status: v1 is feature-complete, not released yet.** Its success criteria still have to be
> measured on the tablet ([#28](https://github.com/Anvret/AndroidNotes/issues/28)). The scope of v2
> is defined. Personal project, installed with adb, not on the Play Store.

## Goals

- **Ink that keeps up with the pen.** Strokes are drawn in a front buffer
  (`androidx.graphics`), rendered with `androidx.ink`, and the next stylus points are predicted
  (`androidx.input` motion prediction). The target: no visible lag at 90 Hz.
- **Never lose ink.** Every stroke is on disk within a second, and a crash never damages what
  is already saved.
- **100% local.** No account, no server, no network permission in v1. V2 adds an optional Google
  Drive sync, off until the user signs in; the data format is ready for it from day one.

## What v1 contains

- A library of notebooks, with a 30-day trash.
- Pages that scroll vertically: A4, A5 or US Letter, portrait or landscape, with a blank,
  lined, grid or dotted background. Swipe twice past the last page to create a new one.
- A page menu (finger long press) to insert, duplicate or delete a page and change its background,
  and a thumbnail view to reorder the pages.
- Tools: pen, highlighter (always under the ink), stroke eraser, lasso (move, resize, rotate,
  recolor, copy, delete), and an optional ruler.
- Only the stylus draws. Fingers scroll and zoom (50% to 400%). Two-finger double tap undoes,
  three-finger double tap redoes. A scribble erases the strokes it touches.
- The stylus buttons switch to the eraser and the lasso.
- A floating toolbar with favorite colors and widths.
- Light, dark or system theme. In dark mode, the pages themselves turn dark.
- PDF export of a page or a whole notebook, as vector strokes.
- Settings: theme, number of favorites, ruler, stylus buttons, scribble to erase, defaults for new
  notebooks, PDF strokes.

The complete scope is in [`docs/mvp.md`](docs/mvp.md). The UI is in French for now.

## Tech stack

| | |
| --- | --- |
| Language | Kotlin |
| UI | Jetpack Compose, Material 3. The ink canvas is a View. |
| Ink | `androidx.ink`, `androidx.graphics` (front-buffered rendering), `androidx.input` |
| Storage | Room for the metadata, one protobuf file plus an append-only journal per page, DataStore for the settings |
| Architecture | MVVM, coroutines, constructor injection (no DI framework) |
| Android | min SDK 34, target SDK 37 |

Target device: Lenovo Idea Tab (90 Hz screen) with the Lenovo Tab Pen.

## Build and run

You need JDK 17 and the Android SDK, with `sdk.dir` set in `local.properties`.

```bash
./gradlew assembleDebug        # build the debug APK
./gradlew testDebugUnitTest    # run the unit tests
```

To install and run the app on a tablet connected with USB debugging, or over wireless
debugging:

```bash
bash scripts/device.sh connect <ip:port>   # wireless only
bash scripts/device.sh run                 # build, install, launch, show warnings and errors
```

## Documentation

- [`docs/mvp.md`](docs/mvp.md): what v1 contains.
- [`docs/v2.md`](docs/v2.md): what v2 adds.
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md): modules, data model, ink pipeline, glossary.
- [`docs/adr/`](docs/adr/): the lasting decisions.
  - [0001](docs/adr/0001-sync-ready-data-format.md): a sync-ready data format.
  - [0002](docs/adr/0002-page-journal.md): an append-only journal per page.
  - [0003](docs/adr/0003-ink-engine.md): `androidx.ink` as the ink engine.
  - [0004](docs/adr/0004-pdf-import.md): import a PDF as a real PDF or as images (v2).
  - [0005](docs/adr/0005-images-on-a-page.md): images on a page (v2).
  - [0006](docs/adr/0006-backup.md): a backup as one file, restored by merging (v2).
  - [0007](docs/adr/0007-drive-sync.md): Google Drive sync, one file per device (v2).
- [`AGENTS.md`](AGENTS.md): working rules for contributors and AI coding agents.

## Roadmap

Work is planned in [GitHub issues](https://github.com/Anvret/AndroidNotes/issues), one milestone
per week.

**V1**: measure the success criteria on the tablet.

**V2**, planned and not in the app yet (full scope in [`docs/v2.md`](docs/v2.md)):

- PDF import, to annotate a PDF in a notebook or start a notebook from one.
- Images, placed in a page or added as a page.
- Backup of all the notebooks in one file, automatic or by hand, and restore.
- Optional two-way Google Drive sync between a person's devices.
- Settings reachable from a notebook, and highlighter opacity.

**Later**: page extension, partial eraser, pressure-sensitive pencil and fountain pen,
auto-corrected shapes, and the rest of "After v1" in [`docs/mvp.md`](docs/mvp.md).

## License

All rights reserved. No license is granted to use, copy or distribute this code.
