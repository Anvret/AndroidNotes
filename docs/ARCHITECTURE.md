# Architecture

Source of truth for the architecture of AndroidNotes. Agents read only the sections their task
touches. Lasting decisions also get an ADR in `docs/adr/`.

## Glossary

Use these names in code, docs and issues. A new domain term is added here before it is used.

| Term | Meaning | Not |
| --- | --- | --- |
| Library | The home screen listing the notebooks. | Home, Dashboard |
| Notebook | An ordered set of pages, with a title. Its thumbnail is its first page. | Note, Document, File |
| Page | One sheet of a notebook: a background plus its strokes. One page file on disk (ADR 0001), plus its journal (ADR 0002). | Sheet, Canvas |
| Background | What is under the ink: a paper template (blank, lined, grid, dotted). After v1, also a PDF page. | Template, Layer |
| Stroke | One pen-down to pen-up line, immutable once finished (ADR 0001). | Line, Path, Drawing |
| Input point | One stylus sample: position, pressure, tilt, time. A stroke is a list of them. | Point, Sample |
| Wet stroke | The stroke being drawn, rendered in the front buffer. | Live stroke |
| Dry stroke | A finished stroke, rendered in the multi-buffered layer and saved. | Committed stroke |
| Tool | What the stylus does: pen, highlighter, eraser, lasso. | Brush, Mode |
| Brush | A tool's settings: color, size, family. | Style |
| Asset | An imported file (PDF, image), stored under its SHA-256 hash. | Attachment |
| Journal | The edits of a page not yet merged into its page file (ADR 0002). | Log, WAL |
| Edit | One undoable user action. | Command, Operation |
| Trash | The deleted notebooks, kept 30 days. | Bin, Archive |
| Ruler | The on-page straight edge. Not a tool: it is used with the pen or highlighter. | Guide |
| Viewport | The part of the pages on screen: position and zoom. | Camera, Window |
| Tombstone | The `deletedAt` mark of a soft-deleted entity. | Deleted flag |

## Data model

Rules: ADR 0001. Saving: ADR 0002.

**Units.** Page units are **millimeters**, origin at the top left of the page. The ruler and the
export use them directly (PDF points = mm × 72 / 25.4).

**Room** holds the metadata. Every entity also has `id` (UUID), `createdAt`, `updatedAt`,
`deletedAt?` and `deviceId`.

| Entity | Fields |
| --- | --- |
| Notebook | `title`, `defaultFormat`, `defaultOrientation`, `defaultBackground` |
| Page | `notebookId`, `orderKey`, `format`, `orientation`, `background` |

- `format`: A4, A5, LETTER. `orientation`: PORTRAIT, LANDSCAPE. `background`: BLANK, LINED, GRID,
  DOTTED. Stored as text, never as enum positions.
- Deleting a notebook marks only the notebook, not its pages, so that restoring it does not bring
  back the pages deleted before.
- The library orders the notebooks by the newest `updatedAt` among the notebook and all its pages,
  deleted ones included. A page action never writes to the notebook row: that would disturb the last
  write wins of a later sync.
- A new or moved page takes an `orderKey` that no page of the notebook has, deleted ones included,
  so that undoing a delete never gives two pages the same key. Undoing a move gives back the old
  key, or one right after it if another page took it since.
- Duplicating a page writes its page file first, then its row: the copy is complete or invisible.
  A crash in between leaves a file without a row, in the folder of the notebook, that nothing shows.
- The Room schema of each version is exported to `app/schemas/` and committed.
- Page extension (after v1) will add a column; nothing to prepare now.
- A page **has received ink** when its page file or journal exists. This one rule decides whether
  the format can still change and which empty pages at the end are removed. There is no flag to keep
  in step.

**Page file** (`PageFile` protobuf): `schemaVersion`, `pageId`, `strokes`. A stroke has:

| Field | Encoding |
| --- | --- |
| `id`, `deviceId` | UUID, 16 bytes |
| `createdAt`, `updatedAt`, `deletedAt?` | epoch milliseconds |
| `orderKey` | fractional index |
| `tool` | PEN or HIGHLIGHTER |
| `brushVersion` | version of the brush look, so old strokes keep theirs |
| `color` | ARGB, the real color (never the dark mode one) |
| `width` | micrometers |
| `x`, `y` | micrometers, delta-encoded packed `sint32` |
| `t` | milliseconds since the stroke started, delta-encoded |
| `pressure`, `tilt`, `orientation` | optional 32-bit floats, 0 to 1 then radians; saved now for the later pressure tools |

**Journal record**: `schemaVersion`, strokes added + strokes whose `deletedAt` changes (`id`,
`updatedAt`, `deletedAt?`), for one edit. Schema: `app/src/main/proto/page.proto`.

- `updatedAt` of a stroke always increases: `max(now, previous + 1)`.
- Order: highlighter strokes, then pen strokes; inside each layer by `orderKey`, then `id`.
- Fractional indexes are base-62 ASCII strings compared byte by byte.
- `deviceId` is a UUID created at first launch.
- The page file ends with a CRC32 of its protobuf bytes (4 bytes, big-endian), checked before they
  are decoded. If it is missing or does not match, the page opens read-only (ADR 0002). Every later
  version of the format keeps this footer, so that a newer file is not taken for a damaged one.

**Files**, in the app's internal storage:

```
files/notebooks/<notebookId>/<pageId>.pb
files/notebooks/<notebookId>/<pageId>.journal
files/notebooks/<notebookId>/<pageId>.journal.corrupt   copy of a damaged journal, then corrupt2...
cache/thumbnails/<pageId>.webp      rebuilt when missing, damaged or outdated
cache/export/                       PDFs being shared
```

- **Thumbnails** (`ThumbnailRepository`): one per page, drawn when it is shown, off the main thread
  and one at a time. After the image, the file holds what it was drawn from (background, format,
  `StrokeRepository.inkVersions`) and a checksum: if they do not match the page, it is drawn again.
- **Settings** (DataStore Preferences, one file, `AppContainer.preferences`): everything in the
  Settings section of `mvp.md`, plus the favorites, the toolbar position and `deviceId`.
- **Trash purge**: at app start, in the background, for notebooks deleted for more than 30 days.
  Files are deleted first, then the rows, so an interrupted purge resumes at the next start.
  "Empty the trash" is the same purge, for every notebook of the trash. A purge first sets
  `deletedAt` to 0: the notebook leaves the trash and can no longer be restored, whatever happens
  next. `RoomTrashPurge` is the only code that deletes rows or whole folders.
- **Backup**: `allowBackup="false"`, because Android's backup would send the notes to Google Drive.

## Ink pipeline

Engine: ADR 0003.

```
stylus event → InProgressStrokesView + prediction → wet stroke on screen
pen up       → Stroke → EditorSession (in memory) → dry stroke on screen
                              └→ queue → page writer (IO) → journal
```

1. `InkCanvasView` hosts the dry layer and, exactly on top of it, one `InProgressStrokesView`
   covering the viewport.
2. Pen down picks the page under the tip. The stroke belongs to that page until pen up. While wet it
   may cross the page edge or the toolbar (no `maskPath`); dry, it is clipped to its page.
3. Input is converted to page units by the matrix given to `startStroke`. The screen never
   influences what is stored.
4. When ink hands it over (at pen up, or up to 500 ms later during fast writing), the stroke joins
   the dry layer and leaves the wet layer **in the same frame**.
5. The edit is then sent to the page writer through a queue (`StrokeRepository.save`). The main
   thread never waits for it. Pages whose edits cannot be written are in `unsavedPages`.

- **Predicted points** are only displayed, never stored.
- **Dry layer**: bitmap tiles of 512 px of the visible part of each page at the current zoom (one
  tile around the view asked in advance), drawn by `CanvasStrokeRenderer` on a software canvas on
  worker threads; a bounded cache drops the least recently drawn. A small preview of each whole page
  is shown until its tiles are ready, and after a zoom. Strokes not yet in a tile are drawn over it
  directly, so a new dry stroke shows in the same frame. Stroke meshes are never kept in a
  `RenderNode`: on the tablet they blanked the pages after a fast scroll (ADR 0003).
  The background is recorded in page units, by `PageRenderer`, which draws on any canvas.
- **Thumbnails** are drawn by `PageRenderer` on a bitmap, strokes included, with plain Android paths
  until the ink engine of ADR 0003 is built.
- **Viewport**: the only conversion between view pixels and page units. 100% zoom is the real paper
  size, from the density the screen reports. It is kept by the session, so a rotation keeps the
  place. When the page list changes, the page being read stays where it is on screen.
- **Fingers** scroll and zoom, the stylus never does. The main thread moves the viewport without
  allocating; only a change of current page reaches `uiState`.
- **Long press**: one finger held in place on a page opens the page menu (`LongPressGesture`). Until
  the next touch, the fingers then do nothing else. Any other pointer cancels it.
- **New page**: `NewPageSwipe` turns two finger swipes past the last page into a new page. The first
  leaves 40 dp of background open (`Viewport.overscrollPx`), the second creates the page when it is
  lifted. A fling, a pinch or a zoom never does.
- **Double tap** of two fingers undoes, of three fingers redoes (`FingerDoubleTaps`). The fingers of
  a tap are down together, stay in place and lift within the system double tap time. The stylus, a
  scroll, a pinch or a finger on the toolbar cancels it.
- **What floats over the canvas** (the toolbar) is told to `InkCanvasView` as a `CoveredArea`: a
  pointer that lands there is ignored, because Compose sends the whole multi-touch event to the view
  as soon as one pointer is on it.
- **Highlighter**: drawn above pen ink while wet, under it as soon as it is dry.
- **Dark mode**: one function maps a real color to its displayed color, for wet and dry strokes and
  backgrounds. The export does not use it.
- **Loading**: the pages on screen plus two on each side. Opening a notebook reads its metadata and
  these pages only.
- A cancelled stylus event (`ACTION_CANCEL`, `FLAG_CANCELED`) cancels the stroke: nothing is saved.
- **Tile updates**: a tile is out of date when a stroke that touches it is added, deleted or
  restored. Counting the strokes, as the prototype does, only works for added ones. A new highlighter
  stroke may show above pen ink until its tiles are redrawn.
- **Finished but not handed over**: for up to 500 ms a finished stroke is still in the wet layer. It
  already counts as ink: leaving the notebook, removing its empty last pages, undo and going to the
  background must all take it into account. Ink's `flush()` and `requestHandoff()` are restricted to
  the library, so they cannot be used for this.
- App killed mid-stroke: every finished stroke survives; the unfinished one is dropped.

## Undo and redo

- An edit on ink (`InkEdit`) = a page + the IDs of the strokes added + those deleted. Undo and redo
  only flip `deletedAt`, and are saved in the journal like any edit.
- Page actions (insert, duplicate, delete, move, background, format) are edits too. Each one returns
  a `PageEdit`, which `NotebookRepository.applyPageEdit` redoes, or undoes once reversed. The page
  keeps its ID: undoing an insert is a soft delete, undoing a delete clears `deletedAt`.
- One history per open notebook, 200 edits, in memory only: it is cleared when the notebook closes.
- `EditHistory` (`EditorSession.history`) runs edits, undos and redos one at a time, in the order they
  were asked: `perform` for a user action, `undo` and `redo` with the function that saves. One that
  fails leaves the history as it was, so it always matches the disk. An edit on ink is recorded with
  `perform` once the pen is up and the stroke is given to `StrokeRepository.save`, never before.
- Undoing an edit on a page that is off screen scrolls to it (`EditorSession.revealPage`, which waits
  for the page list that contains the change). If the undo removes the page, the next one takes its
  place on screen.
- A page created then filled with ink is only soft-deleted by an undo: redo brings its ink back.
- A lasso selection moves inside its page; copy / paste takes strokes to another page.
- The strokes a lasso action creates take the `orderKey` of the strokes they replace.

## Modules and layers

One Gradle module, `:app`; boundaries are packages. Package and application ID:
`com.anvret.androidnotes`. `minSdk` 34: the app has a single target device.

| Package | Contains | May use |
| --- | --- | --- |
| `model` | Notebook, Page, stroke data, page formats, fractional index, `AppSettings`, `ToolSettings`. Pure Kotlin. | nothing |
| `data` | Room, page files and journal, thumbnail files, settings, repositories (interface + implementation) | `model` |
| `ink` | `InkCanvasView`, `EditorSession`, tools, hit testing, undo | `model`, `data` interfaces |
| `export` | PDF export | `model`, `data` interfaces, `ink` rendering |
| `ui` | one package per screen (Compose + ViewModel), theme | all, never `data` implementations |

- `NotebookViewModel` creates an `EditorSession` when a notebook opens. The session owns the loaded
  pages, the viewport, the selection and the undo history.
- `InkCanvasView` works directly with the session. `uiState` only carries what Compose shows
  (active tool, undo available, errors), never strokes.
- Every page action of the notebook screen goes through `NotebookViewModel.editPages`, or `movePage`
  for a move, which run it in the undo history. `EditorSession.showPage` scrolls to a new page once
  it is in the list.
- `AppContainer`, created by the `Application`, builds the repositories and passes them to the
  ViewModels: `ui/AppNavHost.kt` holds the routes and creates each ViewModel with
  `viewModel { XxxViewModel(container.xxxRepository) }`.
- `SettingsRepository` exposes the settings screen's choices as one `Flow<AppSettings>`.
- `ToolbarRepository` keeps the toolbar position, as a share of the free room of the window (0 to 1
  in each direction), so that it is valid in any window. It is saved when a drag ends.
- `ToolSettingsRepository` keeps the brush of the pen and of the highlighter, their favorites, and
  the options of the eraser and the lasso. Six favorites are always stored, whatever the number
  shown. Colors are opaque: the transparency of the highlighter belongs to its look.
- The ViewModel puts these settings in `EditorSession.toolSettings` too, where the ink reads them
  without going through `uiState`.
- A button of the toolbar acts at the first tap; `DoubleTaps` finds the second one by its place on
  screen, because the bar may have changed size in between. The bar then keeps its left edge as far
  as it fits in the window.
- `OpenNotebooks` removes the empty pages at the end of a notebook (never its first page) when its
  `NotebookViewModel` is cleared, in a scope of the application. If the app is killed first, the
  pages stay until the notebook is left again. Opening a notebook waits for this removal.
- The toolbar moves in the placement phase only (`ToolbarPlacement`), and each part of the notebook
  screen reads its own part of `uiState`: neither recomposes the canvas.
- The thumbnail view of the pages (`PageOverview`) is a panel over the notebook, open while
  `uiState.pageOverview` is not null: only then does `uiState` carry the page list. During a drag
  the new order lives in `PageDragState`; the drop makes one call to `NotebookViewModel.movePage`,
  which shows the move at once (`PendingMove`) until the repository gives it back or refuses it.
- The theme setting is given to Android (`UiModeManager.setApplicationNightMode`), which remembers it
  for the splash screen and changes the `uiMode` configuration that `AppTheme` reads. `MainActivity`
  handles this change itself, so it is not recreated.
- Repositories report storage failures as `IOException`, SQLite ones included. A ViewModel catches
  only those, and shows them in its `uiState`. A refused page action (missing page, page with ink)
  is a `PageActionException`, an `IOException` too, with its reason.

**Libraries**: Compose + Material 3, Navigation Compose, kotlinx-serialization (typed routes),
Lifecycle, Coroutines, Room, DataStore Preferences, Wire (protobuf), `androidx.ink`,
`androidx.input:input-motionprediction`. Anything else needs the owner's OK.

`ink-geometry`, the hit testing part of `androidx.ink` (ADR 0003), is approved as a dependency.

**PDF export**: Android's `PdfDocument`, strokes written as vector paths, shared with a
`FileProvider`. No library. A setting chooses how a stroke becomes a path:

- **Exact outline** (default): the filled outline of the stroke as `androidx.ink` shapes it, from
  `ink-geometry`.
- **Simple line**: a line through its points with a constant width, as in the thumbnails.

In both, the highlighter is transparent and under pen ink.

## Screens and navigation

Library (start) → Notebook, Trash, Settings. Navigation Compose with typed routes; only the notebook
ID is passed. The page thumbnails are a view inside Notebook, not a destination. Layout: Figma file
linked in `AGENTS.md`.

## Long-term goal

The Figma mockups show where the app is going, beyond v1. Do not build any of it in v1, but do not
block it either:

| Later feature | How it fits |
| --- | --- |
| Tabs (several open notebooks) | One `EditorSession` per open notebook. Never make it a singleton. |
| Folders, favorites, covers, bookmarks, outline | New Room columns or tables, with a migration. |
| Text, images, shapes, sticky notes | New element types next to `strokes` in the page file and journal, with the same rules (UUID, `orderKey`, `deletedAt`) and a new `schemaVersion`. |
| Imported PDFs, images, audio | Assets stored under their hash (ADR 0001). |

## Not decided yet

- After v1: PDF import (`PdfRenderer` or PDFium), backup format.
