# Architecture

Source of truth for the architecture of AndroidNotes. Agents read only the sections their task
touches. Lasting decisions also get an ADR in `docs/adr/`.

## Glossary

Use these names in code, docs and issues. A new domain term is added here before it is used.

| Term | Meaning | Not |
| --- | --- | --- |
| Library | The home screen listing the notebooks. | Home, Dashboard |
| Notebook | An ordered set of pages, with a title. Its thumbnail is its first page. | Note, Document, File |
| Page | One sheet of a notebook: a background, its images and its strokes. One page file on disk (ADR 0001), plus its journal (ADR 0002). | Sheet, Canvas |
| Background | What is under the ink: a paper template (blank, lined, grid, dotted), or the source of an imported page. | Template, Layer |
| Source | The PDF page or the image that an imported page shows under its ink (ADR 0004). | Background image |
| Image | A picture placed in a page, under all its ink. It can change, unlike a stroke (ADR 0005). | Picture, Photo |
| Stroke | One pen-down to pen-up line, immutable once finished (ADR 0001). | Line, Path, Drawing |
| Input point | One stylus sample: position, pressure, tilt, time. A stroke is a list of them. | Point, Sample |
| Wet stroke | The stroke being drawn, rendered in the front buffer. | Live stroke |
| Dry stroke | A finished stroke, rendered in the multi-buffered layer and saved. | Committed stroke |
| Tool | What the stylus does: pen, highlighter, eraser, lasso. | Brush, Mode |
| Brush | A tool's settings: color, size, family. | Style |
| Asset | An imported file (PDF, image), stored under its SHA-256 hash. | Attachment |
| Journal | The edits of a page not yet merged into its page file (ADR 0002). | Log, WAL |
| Selection | The strokes and images chosen with the lasso, all on one page. | Group |
| Selected image | The one image chosen with a finger. Never together with a selection. | Active image |
| Crop | The rectangle of an image that shows. The whole image is kept. | Cut, Trim |
| Locked image | An image that ignores the fingers, until it is unlocked from the page menu. | Pinned, Frozen |
| Handle | What the stylus grabs on the frame of the selection, or a finger on that of the selected image: 4 corners to resize it, one to turn it. | Grip, Anchor |
| Copied strokes | What "Copier" kept (strokes and images), in memory, to paste in the same notebook. | Clipboard |
| Edit | One undoable user action. | Command, Operation |
| Trash | The deleted notebooks, kept 30 days. | Bin, Archive |
| Scribble | A zigzag of the pen, tight or not, that erases the ink it touches, and itself. | Scratch, Gesture |
| Ruler | The on-page straight edge. Not a tool: it is used with the pen or highlighter. | Guide |
| Viewport | The part of the pages on screen: position and zoom. | Camera, Window |
| Copy (of a notebook) | The same notebook, with the same IDs, as a backup or another device has it. | Version, Duplicate |
| Merge | Making one notebook of two copies. | Import, Sync |
| Purge mark | Says that a notebook was purged, here or on another device. Kept forever, it beats everything (ADR 0007). | Tombstone |
| Tombstone | The `deletedAt` mark of a soft-deleted entity. | Deleted flag |

## Data model

Rules: ADR 0001. Saving: ADR 0002. Imported pages and assets: ADR 0004. Images: ADR 0005.

**Units.** Page units are **millimeters**, origin at the top left of the page. The ruler and the
export use them directly (PDF points = mm × 72 / 25.4).

**Room** holds the metadata. Every entity also has `id` (UUID), `createdAt`, `updatedAt`,
`deletedAt?` and `deviceId`.

| Entity | Fields |
| --- | --- |
| Notebook | `title`, `defaultFormat`, `defaultOrientation`, `defaultBackground` |
| Page | `notebookId`, `orderKey`, `format`, `orientation`, `background`, `widthMm`, `heightMm`, `sourceHash?`, `sourceKind?`, `sourcePageIndex?` |

Two tables have no other field than these: `page_asset` (`pageId`, `hash`) says which assets a page
uses, and `purged_notebook` (`notebookId`, `purgedAt`) holds the purge marks. A mark is never removed.

- `format`: A4, A5, LETTER (`PageFormat.PRESETS`), or CUSTOM for an imported page. `orientation`:
  PORTRAIT, LANDSCAPE. `background`: BLANK, LINED, GRID, DOTTED. Stored as text, never as enum
  positions.
- **Size of a page** (`Page.size`): `widthMm` and `heightMm`, orientation included, are the truth.
  `format` and `orientation` only say how it was chosen: `Page.withFormat` changes all of them.
- **Imported page** (`Page.source` is not null): `sourceKind` is PDF, with `sourcePageIndex` from 0, or
  IMAGE. Its format and its background cannot change, and it is never removed as an empty last page.
- **Migrations** (`Migrations.kt`, `NotesDatabase.open`): without one, the database fails to open; the
  notes are never deleted. Version 2 added the size, the source, `page_asset` and
  `purged_notebook`. Notebooks purged by version 1 have no mark.
- Deleting a notebook marks only the notebook, not its pages, so that restoring it does not bring
  back the pages deleted before.
- The library orders the notebooks by the newest `updatedAt` among the notebook and all its pages,
  deleted ones included. A page action never writes to the notebook row: that would disturb the last
  write wins of a later sync.
- A new or moved page takes an `orderKey` that no page of the notebook has, deleted ones included,
  so that undoing a delete never gives two pages the same key. Undoing a move gives back the old
  key, or one right after it if another page took it since.
- Duplicating a page (with its source and its visible images) writes its page file first, then its
  row and its `page_asset` rows in one transaction: the copy is complete or invisible.
  A crash in between leaves a file without a row, in the folder of the notebook, that nothing shows.
- The Room schema of each version is exported to `app/schemas/` and committed.
- A page **has received ink** when its page file or journal exists, so an image counts. This one rule decides whether
  the format can still change and which empty pages at the end are removed. There is no flag to keep
  in step. A page with a `page_asset` row is not removed either: its first image may be on its way.

**Page file** (`PageFile` protobuf): `schemaVersion`, `pageId`, `strokes`, `images`. A stroke has:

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
| `pressure`, `tilt`, `orientation` | optional 32-bit floats, 0 to 1 then radians (`orientation` as ink counts it: 0 to 2π, 0 along the x axis, clockwise); saved now for the later pressure tools |
| `opacity?` | 0 to 255; absent: the opacity of the `brushVersion` |

An image (`PageImage`) has `id`, `deviceId`, `createdAt`, `updatedAt`, `deletedAt?`, `orderKey`, and:

| Field | Encoding |
| --- | --- |
| `assetHash` | SHA-256, 32 bytes |
| `centerX`, `centerY`, `width`, `height` | micrometers, the place of the **whole** image, before the rotation |
| `rotation` | 32-bit float, radians around the center, clockwise |
| `crop` | left, top, right, bottom, 32-bit floats: fractions of the whole image. It hides a part, and moves nothing |
| `locked` | boolean |

**Journal record**: `schemaVersion`, strokes added + strokes whose `deletedAt` changes (`id`,
`updatedAt`, `deletedAt?`) + the whole new state of the images that change, for one edit. Schema: `app/src/main/proto/page.proto`.

- **`schemaVersion`** is 2. Version 1, without images nor opacities, is read as it is; its page is
  written as version 2 at its next compaction, and a new record can follow old ones in its journal.
  The app of version 1 opens a page with anything of version 2 read-only, checked with its code.
- `updatedAt` of a stroke or an image always increases: `max(now, previous + 1)`.
- `deviceId` of an image is the device of its last change (`PageImage.changedTo`), that of a stroke
  its creator. Between two states of an image, the newest wins, then the greater `deviceId`.
- Order: images, highlighter strokes, then pen strokes; inside each layer by `orderKey`, then `id`.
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
files/notebooks/<notebookId>/<pageId>.pb.corrupt   copy of a damaged page file that a restore replaced
files/assets/<sha256>               an imported file, never changed
files/assets/<uuid>.tmp             an import that is running, or was interrupted
cache/thumbnails/<pageId>.webp      rebuilt when missing, damaged or outdated
cache/thumbnails/<pageId>-dark.webp the same page in dark mode
cache/import/<uuid>                 a copy of an image being imported, deleted at the end or by the next import
```

- **Thumbnails** (`ThumbnailRepository`): one per page and theme, drawn when it is shown, off the main thread
  and one at a time. After the image, the file holds what it was drawn from (background, size, source,
  `StrokeRepository.inkVersions`) and a checksum: if they do not match the page, it is drawn again.
  One that misses an image, or that could not decode it, is shown but not kept.
- **Assets** (`AssetRepository`): always in this order: the file, written and synced under a temporary
  name then renamed; the `page_asset` row; the page or the image that shows it. `import`, or
  `importAll` for several files, keeps the assets from the purge until its block, which saves the
  rows, returns: save them inside, never after. A row only goes away with its page row, so undo and
  the trash always find their assets.
- **Import of an image** (`ImageImporter`, for every way to add one): the picked file is copied first,
  because the source can be another app or the cloud. Then `ImageCodec` checks it entirely, turns it
  upright (EXIF), writes it again if it is progressive or interlaced, and reduces it to 4,000 px, in bands of rows, so that a large image is never whole in
  memory. The result is the asset; an upright image that is small enough keeps its bytes. JPEG stays
  JPEG and PNG stays PNG. What is wrong with the image is an `ImageImportException` with its reason;
  any other `IOException` is the storage. A cancellation never waits for the source.
- **Purge of the assets** (`AssetRepository.deleteUnused`): at the end of every trash purge, so at
  each app start too. It deletes the assets that no row names, and what interrupted imports left. The
  check and the deletion hold the lock that an import takes to name its file. It deletes no asset if
  there is no notebook, or if a notebook folder has no row: Android may then have replaced a damaged
  database by an empty one.
- **Settings** (DataStore Preferences, one file, `AppContainer.preferences`): everything in the
  Settings section of `mvp.md`, plus the favorites, the toolbar position, `deviceId`, and for the
  backup: the folder, the last backup and the interrupted restores (`BackupStore`).
- **Trash purge**: at app start, in the background, for notebooks deleted for more than 30 days.
  Files are deleted first, then the rows, so an interrupted purge resumes at the next start.
  "Empty the trash" is the same purge, for every notebook of the trash. A purge first sets
  `deletedAt` to 0: the notebook leaves the trash and can no longer be restored, whatever happens
  next. The same transaction writes the purge mark, and a row without one is never deleted, so a
  notebook is never gone without its mark. Each purge first marks those already started, so also one
  that version 1 left unfinished. `purgeNotebook` does the same for a purge mark that the merge
  receives, and keeps the mark of a notebook that this device never had. `RoomTrashPurge` is the only code that deletes rows or whole folders, and that has assets deleted.
- **Backup of Android**: `allowBackup="false"`, because it would send the notes to Google Drive. The
  app has its own, see "Backup and restore".

## Ink pipeline

Engine: ADR 0003.

```
stylus event → StrokeRecorder (page units) → InProgressStrokesView + prediction → wet stroke
pen up       → Stroke → NotebookInk (in memory, marked as wet) → queue → page writer (IO) → journal
                              └→ undo history
hand-over    → the stroke is not wet any more → dry stroke
```

1. `InkCanvasView` hosts the dry layer and, exactly on top of it, one `InProgressStrokesView`
   covering the viewport.
2. Pen down picks the page under the tip. The stroke belongs to that page until pen up. While wet it
   may cross the page edge or the toolbar (no `maskPath`); dry, it is clipped to its page.
3. `StylusWriter` converts the points to the units of the model (whole micrometers and
   milliseconds) as they arrive, keeps them in `StrokeRecorder` and gives ink **those same points**,
   never the events. So the wet stroke, the dry one and the one read from the file have the same
   shape. A tool that changes the points (the ruler) does it before the recorder.
4. Pen up saves the stroke at once (`NotebookInk.addWetStroke`), from our own points: it joins the
   strokes of the page, is given to the page writer through a queue (`StrokeRepository.save`) and
   enters the undo history. The main thread never waits for the disk. Pages whose edits cannot be
   written are in `unsavedPages`, and the notebook screen says so.
5. When ink hands it over (at pen up, or up to 500 ms later during fast writing), the stroke joins
   the dry layer and leaves the wet layer **in the same frame**. This only changes who draws it.

- **Predicted points** are only displayed, never stored. While the pressure drops quickly the stylus is
  about to be lifted: they are brought closer to the last real point, down to none
  (`StrokeRecorder.predictionShare`), so that the stroke does not run past its end.
- **Dry layer**: bitmap tiles of 512 px of the visible part of each page at the current zoom (one
  tile around the view asked in advance), drawn by `CanvasStrokeRenderer` on a software canvas on
  worker threads; a bounded cache drops the least recently drawn. A small preview of each whole page
  is shown until its tiles are ready, and after a zoom. Strokes not yet in a tile are drawn over it
  directly, so a new dry stroke shows in the same frame. `DirectStrokeRenderer` fills
  the outline of ink as a path, the same shape as in the tile, never with the meshes of ink: on the
  GPU of a Samsung S24 Ultra they were deformed for a frame at pen up. Stroke meshes are never kept in a
  `RenderNode`: on the tablet they blanked the pages after a fast scroll (ADR 0003).
  The tiles are transparent: the background is recorded apart, in page units, by `PageRenderer`,
  which draws on any canvas. The preview draws the pen as plain lines, which is much quicker.
- **Threads**: the ink of a page is an immutable `PageInk`; an edit makes another one. The workers
  only read the one they were given, the main thread decides whether their result is still wanted.
- **Image layer** (`ImageLayer`): the images are drawn between the background and the tiles of the ink,
  by the GPU, never in the tiles. A stroke therefore draws no image again, and an image that moves
  draws no ink again. `ImagePictures` (plain Kotlin) keeps the decoded pixels: for each image a small
  picture of 512 px at most, and tiles of what is on screen at the resolution of the zoom, decoded by
  their own two threads with `BitmapRegionDecoder`. The tiles on screen take 64 MB at most (the largest
  images are shown less sharp beyond that), 80 MB with those loaded ahead or kept, and the small
  pictures 48 MB. Where a tile is not ready, the tiles of the last zoom or the small picture show. A missing asset shows a gray frame with a
  cross. What could not be read is tried again when other pages are loaded, when the app comes back on
  screen and when an image is imported, never because of the failure itself.
- **Images on any canvas**: `ImageRenderer` places, turns and cuts them, for the screen, the
  thumbnails and the PDF. They keep their real colors in dark mode.
- **Thumbnails** are drawn by `PageRenderer` on a bitmap, strokes included, with plain Android paths:
  at this size they look like those of ink.
- **Viewport**: the only conversion between view pixels and page units. 100% zoom is the real paper
  size, from the density the screen reports. It is kept by the session, so a rotation keeps the
  place. When the page list changes, the page being read stays where it is on screen.
- **Fingers** scroll and zoom, the stylus never does. The main thread moves the viewport without
  allocating; only a change of current page reaches `uiState`.
- **Long press**: one finger held in place on a page opens the page menu (`LongPressGesture`). Until
  the next touch, the fingers then do nothing else. Any other pointer cancels it. On an image that is
  not locked, it opens the menu of the image instead.
- **Fingers on images** (`ImageTouch`, `ImageFrame`, plain Kotlin): a tap selects the topmost image, a
  tap beside it or a second one on it drops it. A drag that starts on the **selected** image or its
  handles moves, resizes or turns it, and the pages wait; on any other image it scrolls. A second
  finger that lands before the image moved gives the touch to the pages, to zoom. The stylus always
  writes: when it lands, the drag is given up and the image is no longer selected.
- **Selected image** (`EditorSession.images`, an `ImageSelection`): nothing is saved before the finger
  is lifted, then the change is one edit; an interrupted drag gives the image its place back. The math
  is in `ImageGeometry.kt`: the proportions never change, and the center of the visible part stays on
  the page, so that an image can always be brought back. The handles stay on screen.
- **Crop** (`ImageSelection.crop`, `CropFrame`): the selected image is shown whole, even beyond its
  page, shaded where it is cut off, with a handle on each corner and side. The handles stay on screen: a
  side that is off the screen comes to its handle when it is dragged, and a button brings back the whole
  image. Fingers beside the handles scroll and zoom; there is
  no tap nor long press. Nothing is saved before it is confirmed, then it is one edit, and what still
  shows does not move (unless its middle is outside the page: it is brought back). The crop is given
  up when the stylus lands, or when the image is changed by an undo, dropped or unloaded.
- **Locked images**: `imageAt` skips them, so a tap, a drag, a pinch or a long press goes to what is
  under them. The page menu unlocks the only one of the page, or starts `EditorSession.unlocking`
  (`ImageUnlocking`): each is shown over the ink, a tap unlocks the topmost one there, and the other
  gestures still move the pages. It ends when none is left, with a tap beside them, or when the stylus
  lands. While images are cropped or unlocked, `uiState.imageMode` shows a bar that ends it, and an
  import that ends places its image without selecting it.
- **New page**: `NewPageSwipe` turns two finger swipes past the last page into a new page. The first
  leaves 40 dp of background open (`Viewport.overscrollPx`), the second creates the page when it is
  lifted. A fling, a pinch or a zoom never does.
- **Double tap** of two fingers undoes, of three fingers redoes (`FingerDoubleTaps`). The fingers of
  a tap are down together, stay in place and lift within the system double tap time. The stylus, a
  scroll, a pinch or a finger on the toolbar cancels it.
- **What floats over the canvas** (the toolbar, the bar of the selection, the panels with buttons) is told to `InkCanvasView`
  as a `CoveredArea`: a pointer that lands there is ignored, because Compose sends the whole
  multi-touch event to the view as soon as one pointer is on it.
- **Fingers while ink is wet**: the wet layer does not follow the pages, so the fingers neither scroll
  nor zoom from pen down to the hand-over (1 s at most after pen up).
- **Ruler** (`Ruler`): it lies in the millimeters of `PageLayout`, like the pages: x from their common
  axis, y from the top. So it scrolls and zooms with them, may lie over two pages of different widths,
  and follows the page under its center when the list changes. It belongs to the session, in memory
  only. `RulerLayer` draws it over the dry layer and takes the fingers that land on it; for the
  pages, those are ignored pointers. While the stylus is down, even where it draws nothing (under the
  ruler, on a read-only page, beside the pages), the fingers move neither the ruler nor the pages, and
  must land again: one may be the palm.
- **Strokes and the ruler** (`RulerGuide`): it gives each point its place before the recorder, one for
  one and without allocating, and does the same to the predicted points from a copy of its state. The
  side of the stroke touches the edge, so no ink is under the ruler. A stroke that starts under it
  draws nothing until pen up. One that starts within 3 mm of a long edge, or 1 mm inside it, stays on
  that line until the pen goes more than 3 mm away, unless it would start outside the page. Another one slides along the
  side it reaches, until it passes the end or comes back more than 3 mm away. A stroke that the ruler
  held, even for one point, is never a scribble. The eraser and the lasso ignore the ruler, whether
  they come from the toolbar or from a button. The frame of the selection, its handles and the circle
  of the eraser are drawn over the ruler.
- **Highlighter**: drawn above pen ink while wet, under it as soon as it is dry. Every new stroke
  saves the opacity chosen in the options of the tool (30 to 80%, 50% by default); a stroke without
  one is drawn at 50% (128 of 255), the look of `brushVersion` 1. `drawnColor` is the only place that
  turns it into a color, for wet and dry ink, thumbnails and the PDF. The pen ignores it.
- **Dark mode**: one function, `PageTheme.shown`, maps a real color to its displayed color, for wet
  and dry strokes, backgrounds, thumbnails and the favorites of the toolbar. It inverts the
  lightness and keeps the hue: black shows as white, white as a dark gray, so that a page stands out
  from what is behind it. A color still too dark to read (pure blue, red) is made lighter, until it
  is as readable as on paper. The highlighter only keeps its hue: all its colors get the same dark
  luminance, before the transparency, so that pen ink stays readable on them.
  Everything that draws takes a `PageTheme`; the default, `LIGHT`, is the real colors, which the
  export uses. `StrokeShape.ink(theme)` gives a stroke as shown; both share one outline.
  The hit tests measure that outline, so they never depend on the theme. The frame, the loop and
  the tint of a selection are the same indigo, through the same function.
- **Theme change**: `DryLayer.setTheme` forgets the pictures of every page (tiles, previews, the
  parts of a selection, what is held during or after a move, live pictures), and refuses those the
  workers are still drawing. The gesture and the selection are not there, so they go on: the moved
  strokes show at their first place until their new pictures are drawn. A stroke that is wet at that
  moment keeps its look until it is dry.
- **Loading**: the pages on screen plus two on each side. Opening a notebook reads its metadata and
  these pages only. The journal of a page is merged when the page is unloaded, and those of the
  loaded pages when the notebook is not on screen any more (background, settings).
- **Read-only pages**: checked at pen down (`NotebookInk.target`). A page still being read accepts
  strokes, but keeps them as drafts: they get their order key and are saved when the read ends, or
  are refused with a message if the page is read-only. An undo waits for them, and `OpenNotebooks`
  saves them first when the notebook is left before the read ends.
- **Order**: a new stroke gets a key after the last one of its page, deleted strokes included.
- A cancelled stylus event (`ACTION_CANCEL`, `FLAG_CANCELED`) cancels the stroke: nothing is saved.
- **Tile updates**: a tile is out of date when a stroke that touches it is added, deleted or
  restored. `PageInk` remembers its last changes with their bounds, so a tile asks what changed in
  its area since it was drawn. A new highlighter stroke may show above pen ink, and a deleted stroke
  may stay, until the tiles are redrawn.
- **Replaced strokes** (`PageScene`, in plain Kotlin): an edit that both removes and adds strokes
  (any action on a selection, its undo) gets new pictures, which take over the tiles it does not
  touch. What was on screen stays there until all the new tiles on screen are drawn, then goes in
  one frame, whatever other edit or selection comes meanwhile. Strokes only added since are drawn
  over it at once. No stroke is shown twice, nor disappears.
- **Finished but not handed over**: for up to 500 ms a finished stroke is still in the wet layer. It
  is already saved, in the undo history and in `NotebookInk`, only marked as wet so that the dry
  layer does not draw it twice. Leaving the notebook, removing its empty last pages, undo and the
  background therefore need nothing special. Deleted or undone while wet, it never becomes dry; ink
  cannot take it back, so it stays visible until the hand-over. `WaitingStrokes` matches the IDs of
  ink with ours.
- **The wet view is replaced** when its surface goes away or changes (rotation, 180 degrees included,
  background) while a stroke is being drawn, waits, or was handed over less than 1 s ago: ink 1.0.0
  may then never hand over again. The finished strokes become dry at once, the unfinished one is
  dropped. The same happens if strokes still wait 1 s after pen up. Otherwise the view is kept,
  because ink never stops the thread of an old one. `StrokeWriter` decides this, without Android.
- **Eraser** (`StylusEraser` for the events and the circle that shows its size, `StrokeEraser` for the
  rest): for each event, it deletes the strokes touched since the last one, on every visible page it
  crosses. It tests the way between the points, not only the points. The events come once per frame:
  the eraser does not need the unbuffered ones. The pages stay in place meanwhile. A page read-only
  or still being read keeps its strokes. A stroke erased while wet stays visible until the hand-over.
- **An eraser gesture is one edit**: the strokes leave the screen as soon as they are touched, but are
  deleted in memory only (`NotebookInk.Erasing`). At pen up, the gesture is saved as one journal
  record for each page it touched, and enters the undo history. An interrupted gesture
  (`ACTION_CANCEL`, rotation, background, notebook left) ends there and is saved the same way, before
  any compaction. If the app is killed with the eraser down, the unfinished gesture is dropped: its
  strokes come back. A page read again during the gesture gets its deletions again.
- **Hit testing**: `HitTesting.kt` for every tool. `TipPath.findTouched` finds the strokes of a page
  that a round tip touches along a path: bounding boxes first, then `StrokeHitTest`. For each move,
  `TipArea` is what the tip covers of the page, cut at its edges: ink hidden beyond them is never
  touched. The real `StrokeHitTest`, `InkHitTest`, compares it with the outline of ink with
  `ink-geometry`; unit tests use another. The spatial indexes are built on a worker, for the pages on
  screen while the eraser is chosen, or at the first measure if it comes sooner. A page that leaves
  the screen, another tool or a view that goes away cancels this work.
- **Lasso** (`StylusLasso` for the events and the drawing, `StrokeLasso` for the rest): the stylus
  draws a loop on one page (`LassoLoop`, at most 1024 points), closed by a straight line. At pen up
  it selects the strokes whose visible ink is inside or touches the line, or only those entirely
  inside, as the option says. With the option "also select images" (`lassoSelectsImages`, on by
  default), it selects the images of the page the same way (`LassoLoop.findImages`): only what shows
  counts (`VisibleImage`: crop, turn, cut at the page edge), a loop drawn entirely inside an image
  does not select it (notes written on a photo are selected alone), and a locked image is never
  selected. A tap selects nothing. Landing on a handle of the selection resizes or
  turns it, elsewhere in its frame moves it, anywhere else drops it. Another tool chosen meanwhile gives the gesture up. The events come once per frame, and the pages stay in place.
- **Stylus buttons**: `StylusButtons` is the only place that knows which button gives which tool, and
  `ToolSwitch` (`EditorSession.tools`, plain Kotlin) decides the tool of the stylus: that of a button
  (held, or pressed once, as the setting says), else the lasso while strokes are selected, else the
  one chosen in the toolbar (`EditorSession.tool`). `StylusButtonReader`
  reads the buttons in every event of the stylus, so a missed press or release is found at the next
  one. Compose sends old hover events again when the layout changes, so once the stylus sent button
  events, a hover event counts only if it comes back in range, or moved well after them. A gesture
  keeps its tool until pen up. The toolbar shows `ToolSwitch.tool`, which only changes with the tool.
- **After the lasso button**: the selection can still be changed without the button. A gesture outside
  it drops it (`EditorSession.land`) and writes or erases as usual, unless the selection was on screen
  and the gesture is a tap: short and in place for the pen, in place for the eraser.
- **Selection** (`EditorSession.selection`, an `InkSelection`): it goes away with its page (unloaded,
  deleted), with any of its strokes (undo, redo), when one of its images is changed by something
  else (undo, lock), when another tool is chosen in the toolbar and when a gesture starts with another
  tool. A rotation of the tablet keeps it. The strokes that an action makes become the selection,
  with the images it changed. New actions on it go through `NotebookInk.changeTogether`: strokes and
  images in one edit, one journal record, one undo step. Recolor changes only the strokes: its button
  is hidden when only images are selected. The images are not tinted: `StylusLasso` draws a line
  around each one, and `ImageLayer` draws them where the stylus holds them, at once, while the
  strokes wait for their tiles.
- **Moving, resizing or turning a selection** saves nothing before pen up, and nothing at all if it
  is interrupted (`ACTION_CANCEL`, rotation of the tablet, background) or ends as it started. The
  change in progress is a `Similarity` (place, size and direction, same proportions), always counted
  from the saved strokes. `Stroke.changedBy` applies it, rounded once to the micrometer.
  `PageLimits` keeps a point near the middle of each stroke on the page: a stroke can be cut by the
  edge, never hidden entirely, and the middle of what shows of each image. Images get the same change
  (`PageImage.changedBy`); one within 1e-5 rad of a quarter turn is straight.
- **Resize**: around the opposite corner of the frame, from 2 mm for the longest side (or strokes
  20 µm wide) to the size of the page. With images, the first limit reached stops all of it: 5 mm
  for the side of an image, the page for the whole selection. Past the opposite corner, the selection
  stays at its smallest size. With the widths kept (`FixedWidths`), only the points are resized: the
  edges of the ink are computed from both, so that the opposite corner stays and the frame fits the
  ink; images are scaled like the points. A dot then has nothing to resize.
- **Turn**: around the center the selection had when it was made, which follows its moves. The angle
  since then is kept (`SelectionTurn`), so the selection can come back exactly to its first
  direction, which is one of the 4 it snaps to. The frame turns with the strokes, then is straight
  again. Near an edge the strokes are pushed back on the page; where they are too long for it, they
  stop turning.
- **Handles** (`SelectionFrame`): they are kept on screen and beside the toolbar: a corner under it
  is grabbed on one of its sides. The one that turns also stays away from the center.
  They come before the inside of the frame, but leave the middle of a small one to move it.
- **Copy and paste** (`CopiedStrokes`): strokes and images, in the memory of the `InkSelection`, so
  for this notebook until it is closed. Each paste first registers the page as a user of the assets
  of the images (ADR 0004); if that fails, nothing is pasted. Then one edit (`NotebookInk.add`) makes
  new strokes above those of the page and new images (new IDs, same order) above its images,
  entirely on it, and smaller only if they are larger than it, never below the smallest size of an
  image (the copy then goes beyond the page, the middle of each image stays 2 mm inside it). It
  switches to the lasso.
- **Lifted strokes**: a move draws no tile again. As soon as there is a selection, and once the page
  itself is drawn, `DryLayer` prepares two sets of tiles (`LiftedInk`): the page without the selected
  strokes, which shares the tiles they do not touch, and those strokes alone, drawn moved, resized or turned.
  Both come from `InkPainter`, like all dry ink. `PageScene` shows them in place of the page from
  the first move until the tiles of the page show its result, always in one frame. The
  `SelectionPosition`, the same object from move to move, tells where they are. While they are lifted, the strokes are above the others. They serve again for the next move;
  any other action makes new ones, with a new `SelectionPosition`.
- **Live strokes** (`LiveStrokes`): stretched tiles are wrong when the widths do not follow the size,
  and when a highlighter turns, because its tip does not. A worker then draws the visible selected
  strokes as they will be, one picture at a time, and the last one is stretched meanwhile. So the
  strokes are always at the right place, and their details a bit late.
- **Bar of the selection** (`SelectionBar`): the canvas tells the place of the frame at each draw,
  and only the placement phase of the bar reads it. It is hidden during a move.
- **Scribble to erase**: a pen stroke is saved at pen up like any other, as ordinary ink. Then
  `isScribble` looks at its shape on the main thread (in page units, so the zoom changes nothing);
  its limits are together in `ScribbleLimits`. Only for a scribble, `ScribbleEraser` searches on a
  worker for the pen and highlighter strokes it touches. Two back-and-forths are enough, so large
  letters have the shape too: `Scribble.isOver` tells a scribble from them and from the filling of a
  shape. The middle of a third of the passes must go over ink that is already there.
  The dots and accents of the erased letters go away too, even untouched (`findOrphanMarks`): those
  whose closest letter is erased. If so, `NotebookInk.eraseScribble` deletes all that is touched and the
  scribble in one journal record. The next stroke never waits. If the app is killed in between, the
  scribble is still there as ink. A scribble that is over nothing stays ink, and so does one on a
  page still being read. The setting is read at pen up from `EditorSession.scribbleToErase`,
  which is off until it is known.
- **Tiles while erasing**: only those on screen are drawn again, neither those around nor the
  previews. A request that waits for a worker follows the ink (`PictureRequest.update`); one being
  drawn is finished and shown, so that changes that never stop do not starve a tile.
- **Direct drawing**: at most 64 strokes per frame are drawn over the tiles by the main thread, the
  topmost of each tile first; the others wait for their tiles. A stroke over several tiles counts
  once. The few strokes a preview misses (32 at most) are always drawn. The workers run at a lower
  priority.
- **Leaving with the stylus down**, by a button of the toolbar (library, settings):
  `EditorSession.finishGestures` comes before the navigation. The stroke ends where it is and is saved
  like any other, but never taken for a scribble; an eraser gesture is saved, a move of the selection
  is given up. The rest of the touch does nothing (`TouchGate`): the
  view stays under the next screen for the time of the fade. Later would be too late: the touch
  is cancelled when the view goes away. The back gesture of Android does not go through this: it still
  drops the unfinished stroke.
- App killed mid-stroke: every finished stroke survives; the unfinished one is dropped.

## Merging two copies of a notebook

Rules: ADR 0001, 0005 and 0007. `NotebookMerger.merge` puts a `NotebookCopy` (rows, page contents,
purge mark) into this device and says what became of each page. It is the only entry for the backup
and the sync: no network, no ZIP, no UI there.

**Rules** (`data/merge/MergeRules.kt`, pure functions, tested on thousands of generated copies): the
order, the grouping and the repetition of the merges never change the result.

- **Union by ID.** For the same ID the newest `updatedAt` wins. For two changes at the same time:
  - an image follows its `deviceId`, that of the device of its last change;
  - the `deviceId` of a stroke or a row is its creator, the same in both copies. So a state that is
    not deleted wins, then the first deletion, then the greatest values.
- **An image** (`mergeImages`) keeps its newest state whole: place, size, turn, crop, lock, order and
  deletion move together, never field by field. A move older than a deletion stays deleted; a crop
  or a lock newer than it brings the image back.
- **A stroke** only changes by its deletion. If its ink differs, one copy is damaged: the ink with the
  most points is kept, with the newest deletion.
- **Ink newer than a deletion** (the `updatedAt` of any stroke or image of the page: drawn, erased,
  restored, changed) brings back the page, and its notebook. `updatedAt` of the row stays as it is.
- **Whether a copy had ink does not matter**: a page deleted while it was empty (an empty last page
  removed by the app) hides the older ink of the other copy, and the newest paper (format,
  orientation, size) can cut it. The ink stays in the page file and the result tells it, see
  `hiddenInk`. Two papers chosen at the same time: the larger one.
- **Purge**: a purge mark beats everything. Once a purge has started (`deletedAt` = 0), here or in the
  copy, nothing is merged. Nor is a notebook that has a mark here: its ID never comes back, even if the
  mark came first. A mark received for a notebook on screen is only written once its purge can start.
- Two pages can get the same `orderKey`: their ID then gives their order.

**Writes** (`RoomNotebookMerger`), so that the app can be killed at any step and the same merge run
again: the row of a new notebook; then for each page its ink, then its row; the row of the notebook
last, only if it did not change meanwhile.

- The ink goes through the page writer (`StrokeRepository.merge`), after the edits still waiting: a
  new page file, then the journal is deleted, as in a compaction. Nothing new: nothing is written.
- Page rows are written inside `RoomNotebookRepository.pageAction`, like any page action.
- `page_asset` rows are added even if the file is missing: it never stops the ink. The result lists
  the missing assets. It also lists the pages with ink that does not show (`hiddenInk`): on a deleted
  page, or past the edge.
- The ink is saved and shown together, even if the caller is cancelled in between.
- A page that one side cannot read, or from a newer version, keeps its files and its row. The
  deletion of its notebook is then refused: its ink may be newer.
- **On screen** (`OpenInk`, implemented by `NotebookInk`): the merge waits until the drafts of the
  page are saved and nothing touches the screen (`ScreenTouches`, one field written when the first
  pointer lands and the last one leaves). It shows the result at such a moment too, computed on a
  worker. `PageInk.mergedWith` takes the strokes and the images of the merged page file, by the same
  rules, also for merges that came while the page was being read: a merged image shows at once,
  and a finger never changes its old state. An image change is not another picture `version`: only
  the image layer draws it. A selected image that the merge changes follows it, one it deletes is
  dropped, and a crop in progress is given up, like after an undo. A selection (finger or
  lasso) is dropped when a merge gives its page another paper, and the image menu closes when the
  images of its page change. It is not in the undo history, whose edits only hold IDs: they
  work on the merged strokes. An undo of an image writes its old state with a new `updatedAt`, so
  it wins over what a merge brought before it. Deletions and purges of what is on screen wait for the first merge after it is closed.
- **A deletion** runs in `OpenNotebooks.runIfClosed`: only if the notebook was neither opened nor
  closed since its ink was looked at. A screen opened meanwhile waits for the end before it reads.
- **The page list**: the merge announces each row before it writes it (`OpenInk.expectPage`). As long
  as something touches the screen, `EditorSession.updatePages` leaves these rows as they were, and
  shows at once what the user did. The rest comes at the end of the touch.

## Backup and restore

Rules: ADR 0006. `BackupRepository` is the only entry, in `data/backup`; one backup or restore runs
at a time, in the scope of the application.

**The file** (`backup.proto`, `BackupFormat.kt`) is a ZIP, its entries in this order:

```
androidnotes-backup          BackupHeader: version, date, automatic or not, device
pages/<pageId>.pb            the page, its journal merged in; none for a page without ink
damaged/<pageId>.pb          the files of a page that cannot be read entirely, as they were
damaged/<pageId>.journal
assets/<sha256>              an asset
damaged/<sha256>             an asset whose content is not what its name says
manifest                     BackupManifest: header, rows, size and SHA-256 of every other entry
```

Each page of the manifest lists the assets that it uses (`asset_hashes`): its `page_asset` rows,
its source and the images of its file, deleted ones included. A restore gives them back as rows,
also to a page that cannot be read, whose images would otherwise be purged.

- The header is first, so that a file is known from its first bytes. The manifest is last, so a file
  that is cut has none. Never trust the name of the file, only its header.
- `BACKUP_VERSION` is 1. Unknown fields are ignored; what an older app would misread, a new page
  `schemaVersion` included, makes it refuse the file. `test/resources/backup-v1` keeps a sample.
- `checkBackup` reads the whole file as a stream: names (a fixed list of forms, no path), no name
  twice, sizes bounded while unpacking, hashes, every page file decoded, entries equal to the
  manifest. The ZIP list at the end of the file is not used, so damage there changes nothing.

**Making one** (`BackupCreator`), while the user writes:

- Each page is read with its row inside `RoomNotebookRepository.pageAction`, after the edits still
  waiting. Pages and notebooks created meanwhile are added. A notebook whose purge starts is left out.
- A page that cannot be read keeps its raw files in the backup, and the report says it. A file that
  the disk refuses to give back (`StoredPage.hasLostFiles`) is missing from the backup: the report
  says NOT_SAVED, `BackupReport.isComplete` is false, and no state is remembered, so the next backup
  is never skipped as useless. #89 must not delete older backups after an incomplete one.
- Written as `….zip.tmp`, read back and compared, then renamed, never over another file. If the
  folder cannot rename: copied to the final name, checked again, then the temporary file is deleted.
  A folder can number a name it has already (`….zip (1).tmp`): `BackupNames` knows both forms.
- A failure or a cancel deletes the temporary file. If the app is killed it stays, and a backup made
  a day later or more deletes it. In a folder that cannot rename, a kill during the copy can leave a
  partial file under a final name: a restore refuses it.

**Restoring** (`BackupRestorer`): the whole file is checked, then the assets are imported, then each
notebook goes through `NotebookMerger`. Entries are checked again as they are read.

- A notebook in the trash or purged since comes back as a copy. Its IDs are computed from the old ones
  (`restoredId`), so restoring again finds the copy instead of making another one. A copy purged
  too is followed by the next one. A notebook without a row nor a purge mark keeps its IDs, even
  if its copy is here: this device never had it, or version 1 purged it without a mark.
- One that was in the trash in the backup already keeps its ID, unless it was purged here: then its
  copy comes back in the trash. If the user has that copy in the library, it stays there.
- A notebook purged while it is being restored is restored again at once, as a copy.
- A notebook that arrives in the trash, or that is there for more than 30 days, counts its 30 days
  from the restore (`NotebookCopy.trashedAt`), or from the date of the backup or its deletion there
  if they are later: a clock behind would make its ink newer than its deletion, and the next merge
  would take it out of the trash.
- A damaged page file of the device is replaced through `PageStore`, which keeps a copy of it. One
  that the disk refuses to read is left alone.
- A missing asset never stops the ink. The report counts only those that a page shows. An asset
  already here and good is not written again, only kept from the purge (`AssetImporter.import` with
  its hash); a damaged one is replaced.
- A page cut when the backup was made (a raw journal under `damaged/`) is restored with what could
  be read, and counted with the damaged ones.
- A page whose files the disk did not give back when the backup was made (unreadable, no file in
  the backup) gets its row without ink on a device that does not have it: its place and its source
  stay. A merge from elsewhere leaves such a page out.
- **Interruption**: the file is remembered just before the first change, and forgotten when that
  same file is restored to its end, or ignored. Several can be remembered: restoring another file
  does not forget them. The settings offer to resume each one. A resumed restore that fails before
  any change says that what it did before stays (`BackupTask.Failed.wasResumed`).

**Automatic backup** (`AutoBackup`, plain Kotlin; `AutoBackupWorker` runs it):

- `AutoBackupWorker` is a periodic WorkManager work, once a day, battery not low.
  `followAutoBackup` (started by `AndroidNotesApp`) schedules it while the setting is on and a folder
  is chosen (`BackupRepository.hasFolder`, which does not look at the folder), and cancels it
  otherwise. WorkManager adds WAKE_LOCK, ACCESS_NETWORK_STATE, RECEIVE_BOOT_COMPLETED and
  FOREGROUND_SERVICE to the merged manifest, never INTERNET.
- A run does nothing if the setting is off, without a folder, if a backup was already made that day
  (local calendar day; a failed run or one that did not end does not count), or if
  `hasChangedSinceLastBackup(evenIfIncomplete = true)` says no: a hash of the rows and of the
  versions of the ink, taken before the last backup (made by hand or not), and only while that
  backup is still in the folder, by name. After an incomplete backup that hash is kept apart
  (`lastIncompleteState`): a backup by hand is then never useless, but a page that stays unreadable
  does not make the same incomplete backup every day. An app without any notebook (NOTHING_TO_SAVE)
  changes nothing.
- It records that it started (`AutoBackupResult.STARTED`), then calls `backUp(isAutomatic = true)`:
  the file is named `AndroidNotes auto <date>.zip`, and its header says automatic. If Android stops
  the work or the app is killed, the settings show a run that did not end.
- The app remembers the names of the automatic backups it made, and whether each is complete
  (`AutoBackupState.ownBackups`); names no longer in the folder are forgotten. Only these files, by
  exact name, with an automatic header of this device (`SavedBackup.isFromThisDevice`), can be
  deleted: a copy made by the user, a backup of another device or install, or one made by hand never
  is.
- Old backups are deleted by `automaticBackupsToDelete`, inside `deleteAutomaticBackups`, which
  holds the lock of the backups and restores (a restore that runs keeps its file) and never deletes a
  file named by an interrupted restore. The new one counts first, then the others the newest first;
  one dated after now is neither counted nor deleted. The 3 newest complete ones that are restorable
  (read entirely with `isRestorable`) stay. An incomplete one stays only if it is the newest and no
  complete one is newer; after an incomplete new one, only older incomplete ones are deleted, so an
  incomplete backup never makes a complete one go. One that is not restorable does not count, and
  stays until 3 complete ones are newer. If a file cannot be read now, or the folder does not answer,
  nothing is deleted.
- The result of the last run (`AutoBackupRun`: DONE, INCOMPLETE, FAILED with its `BackupError`,
  STARTED) and the setting are kept by `AutoBackupRepository` in DataStore. The settings show them;
  there is no notification.
- The library offers once to choose the folder (`BackupOfferViewModel`): while there is none and it
  was never offered. Any answer counts, a picker closed without a folder too.

**Last backup** shown in the settings: the one the app remembers if its file is still in the folder,
else the newest one of the folder, from the headers of the files named `AndroidNotes…` (after a
reinstall). In a slow cloud folder, reading these headers can take time.

`DocumentBackupStorage` decides what to make of the answers of the folder, in plain Kotlin over
`DocumentAccess`; `AndroidDocumentAccess` is the only code that talks to the folder
(`DocumentsContract`). Every exception of the other app becomes an `IOException`.

## Undo and redo

- An edit on an image (`ImageChange` in an `InkEdit`) = its state before and after. Undo writes the
  old state with a new `updatedAt` (ADR 0005). Forward and backward go past one image, or past all
  those that share its `orderKey`.
- An edit on ink (`InkEdit`) = a page + the IDs of the strokes added + those deleted, or one of these
  for each page if it covers several (`InkEdits`: an eraser gesture). Undo and redo only flip
  `deletedAt`, and are saved in the journal like any edit.
- Page actions (insert, duplicate, delete, move, background, format) are edits too. Each one returns
  a `PageEdit`, which `NotebookRepository.applyPageEdit` redoes, or undoes once reversed. The page
  keeps its ID: undoing an insert is a soft delete, undoing a delete clears `deletedAt`. Undoing a
  format leaves it as it is if a merge brought ink meanwhile.
- One history per open notebook, 200 edits, in memory only: it is cleared when the notebook closes.
- `EditHistory` (`EditorSession.history`) runs edits, undos and redos one at a time, in the order they
  were asked: `perform` for a user action, `undo` and `redo` with the function that saves. One that
  fails leaves the history as it was, so it always matches the disk. An edit on ink is recorded with
  `perform` once the pen is up and the stroke is given to `StrokeRepository.save`, never before. An
  eraser gesture holds the queue from its first deletion to its end: an undo asked meanwhile waits,
  then undoes all of it.
- A scribble is two edits: its own stroke, then the erasure, which holds the queue during the search.
  One undo brings back all the ink, scribble included; the next one removes the scribble.
- Undoing an edit on a page that is off screen scrolls to it (`EditorSession.revealPage`, which waits
  for the page list that contains the change). If the undo removes the page, the next one takes its
  place on screen.
- A page created then filled with ink is only soft-deleted by an undo: redo brings its ink back.
- A lasso selection moves inside its page; copy / paste takes strokes and images to another page.
- The strokes a lasso action creates take the `orderKey` of the strokes they replace.

## Modules and layers

One Gradle module, `:app`; boundaries are packages. Package and application ID:
`com.anvret.androidnotes`. `minSdk` 34: the app has a single target device.

| Package | Contains | May use |
| --- | --- | --- |
| `model` | Notebook, Page, stroke data, page formats, fractional index, `AppSettings`, `ToolSettings`, `PageTheme`. Pure Kotlin. | nothing |
| `data` | Room, page files and journal, assets, thumbnail files, settings, backups, repositories (interface + implementation) | `model` |
| `ink` | `InkCanvasView`, `EditorSession`, tools, hit testing, undo | `model`, `data` interfaces, merge rules of `data/merge` |
| `export` | PDF export: `NotebookExporter`, and how a stroke becomes a path (`PdfStrokeRenderer`) | `model`, `data` interfaces, `ink` rendering |
| `ui` | one package per screen (Compose + ViewModel), theme | all, never `data` implementations |

- `NotebookViewModel` creates an `EditorSession` when a notebook opens. The session owns the ink of
  the loaded pages (`NotebookInk`), the viewport, the ruler, the selection and the undo history.
- Every change of strokes goes through `NotebookInk`: a stroke of the stylus with `addWetStroke`, an
  eraser gesture with `startErasing`, a scribble with `eraseScribble`, an action on a selection
  (strokes and images in one edit) with `changeTogether` or `delete`, a paste with `add`, which take
  images too, an image with a finger with `addImage`, `changeImage` or `deleteImage`, an undo or a
  redo with `apply`. It keeps the memory, the files and the screen equal, and never saves on a
  read-only page. A merge writes the files itself, then shows its result with `showMerged`.
- `InkCanvasView` handles the fingers and gives the stylus to `StylusWriter`; `DryLayer` draws the
  finished strokes.
- `InkCanvasView` works directly with the session. `uiState` only carries what Compose shows
  (active tool, undo available, errors), never strokes.
- Every page action of the notebook screen goes through `NotebookViewModel.editPages`, or `movePage`
  for a move, which run it in the undo history. `EditorSession.showPage` scrolls to a new page once
  it is in the list.
- `AppContainer`, created by the `Application`, builds the repositories and passes them to the
  ViewModels: `ui/AppNavHost.kt` holds the routes and creates each ViewModel with
  `viewModel { XxxViewModel(container.xxxRepository) }`.
- `SettingsRepository` exposes the settings screen's choices as one `Flow<AppSettings>`.
- The settings screen has two ViewModels: `SettingsViewModel`, and `BackupViewModel` for the backup
  and the automatic backup. A
  backup goes on when the screen is left, and its result waits there until it is read.
- `ToolbarRepository` keeps the toolbar position, as a share of the free room of the window (0 to 1
  in each direction), so that it is valid in any window. It is saved when a drag ends.
- `ToolSettingsRepository` keeps the brush of the pen and of the highlighter, their favorites, and
  the options of the eraser and the lasso. Six favorites are always stored, whatever the number
  shown. Colors are opaque: the opacity of the highlighter is a setting apart, the same for all its
  colors.
- The ViewModel puts these settings in `EditorSession.toolSettings` too, where the ink reads them
  without going through `uiState`.
- A button of the toolbar acts at the first tap; `DoubleTaps` finds the second one by its place on
  screen, because the bar may have changed size in between. The bar then keeps its left edge as far
  as it fits in the window.
- An image is imported in the `viewModelScope`, one at a time, while the notebook can be used. Leaving
  the notebook gives it up, unless it is being put on its page: `OpenNotebooks` then waits for it.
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
- **Test notebook**, only in the debug build (`app/src/debug`, package `debug`, tests in
  `app/src/testDebug`): a shortcut of the app icon opens `TestNotebookActivity`, which makes a
  notebook of 100 pages of dense ink through the repositories, to measure the app with. The release
  build has none of it, and nothing in `main` knows about it.

**Libraries**: Compose + Material 3, Navigation Compose, kotlinx-serialization (typed routes),
Lifecycle, Coroutines, Room, DataStore Preferences, Wire (protobuf), `androidx.ink`,
`androidx.input:input-motionprediction`, WorkManager (`work-runtime-ktx`, for the automatic
backup). Anything else needs the owner's OK.

`ink-geometry`, the hit testing part of `androidx.ink` (ADR 0003), is approved as a dependency.

**PDF export**: Android's `PdfDocument`, strokes written as vector paths, saved in the
public Downloads folder. No library. A setting (`AppSettings.pdfStrokeStyle`), read once when an
export starts, chooses how a stroke becomes a path:

- **Exact outline** (default): the filled outline of the stroke as `androidx.ink` shapes it, from
  `ink-geometry`.
- **Simple line**: a line through its points with a constant width, as in the thumbnails
  (`StrokePathRenderer`). A stroke that stays in place is a filled disc, so that it does not depend
  on how PDF code and viewers treat a line without length.

In both, the highlighter has the opacity of each stroke and is under pen ink, and the images are under all the ink.

- **Images**: at 200 dots per inch. `PdfDocument` keeps their pixels until the file is written, so all
  the pages share 384 MB (`ImageBudget`): beyond that, the images of a page are less sharp.
  What is cropped out is never in the file, nor what is beyond the page (a turned image keeps a bit of it).
  One that cannot be read is a gray frame, and the message at the end says how many there are.

- **One path per stroke**; an outline is filled with the "winding" rule, as ink does: a stroke that crosses itself
  has no hole and, transparent, gets no darker.
- **One page at a time**: `PdfNotebookExporter` loads the strokes of a page, draws it, and forgets
  them. `PdfDocument` still keeps the drawing of every page, in native memory, until the file is
  written.
- **Size**: `PdfDocument` only takes whole points, so a page is at most 0.18 mm away from its real
  size. What is on it is exactly at scale.
- **Read-only pages**: a page that cannot be read completely stops the export with a message.
  A journal cut at a damaged record (ADR 0002) is not read-only: its page is exported, like it is
  shown, without the lost edits and without a message.
- **Full disk**: `PdfDocument.writeTo` hides the exceptions of its stream. The exporter keeps the
  first one itself, and deletes the file.
- **Saving**: `DownloadsFolder` creates the file in Downloads through `MediaStore`, without any
  permission. It stays "pending", so hidden from the other apps, until it is complete, and never
  replaces a file of the same name. A failed or cancelled export deletes it; if the app is killed,
  Android does it some days later.
- **Sharing**: only from the button of the message that says the PDF is saved. The share intent gives
  read access to this one file.
- **Lifetime**: the export runs in the `viewModelScope` of the screen (`PdfExport`):
  a rotation keeps it, leaving the screen cancels it.
- An export first waits for the strokes that are not given to `StrokeRepository` yet: those of a
  notebook just left (`OpenNotebooks`), or of a page still being read (`NotebookInk.awaitLoaded`).

## Screens and navigation

Library (start) → Notebook, Trash, Settings; Notebook → Settings. Navigation Compose with typed routes; only the notebook
ID is passed. The page thumbnails are a view inside Notebook, not a destination. Layout: Figma file
linked in `AGENTS.md`.

**Settings over a notebook.** The settings go back to the screen that opened them. Meanwhile the
notebook stays in the back stack: its view is gone, but its `NotebookViewModel` and `EditorSession` are
not, also after a rotation or a theme change. So the page list, place, zoom, tool, selection, ruler and
undo history are found again as they were, the notebook does not count as closed (`OpenNotebooks`), and
its ViewModel goes on following the settings. The new view takes the theme when it is created and draws
everything again from the session. The settings close without a fade: they would take the first stroke. Only if Android killed the app meanwhile does the notebook open again
at its first page.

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

- The library that exports imported pages (ADR 0004, point 6).
