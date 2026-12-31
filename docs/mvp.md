# MVP (v1) scope

Status: agreed with the owner (2026-12-29). This is the source of truth for what v1 contains.
Anything not listed here is out of v1; ask before adding it.

## Frame

- Native Kotlin app for handwritten notes on a tablet with a stylus. PDF annotation is the end goal
  but is **out of v1**.
- 100% local; the data format is ready for a later sync (`docs/adr/0001-sync-ready-data-format.md`).
- UI language: **French** for now. Every user-visible text lives in `strings.xml` so other
  languages can be added later.
- **Dark mode is in v1** (see [Theme](#theme)).

## Library and notebooks

- Structure: library → notebooks → pages. No folders.
- The library lists the notebooks; a notebook's thumbnail is its first page.
- Create a notebook (name, default page format, default page background), rename it, delete it.
- Deleted notebooks go to a **trash for 30 days** (tombstones, per ADR 0001), then are purged.

## Pages

### Layout and scrolling
- Pages scroll **vertically and continuously**, with a small gap between two pages.
- Page formats keep their **real relative dimensions** at the same scale: an A5 page is smaller
  than an A4 one, a landscape A4 is wider than a portrait A4.

### Creating a page at the end
- Two swipes. The first swipe past the last page overscrolls by about 40 px of background, showing
  "swipe again to create a new page" (in French). A second swipe down creates the page.
- The new page uses the **notebook's default format** and background.
- When leaving the notebook, **every page at the end that never received a stroke is removed**,
  from the last one back to the last page with ink. The first page is never removed.

### Formats and backgrounds
- Formats: A4, A5, US Letter, each portrait or landscape. Default: A4 portrait.
- Each notebook has a default format; a page can have its own format.
- In v1 a page's format can be changed **only while the page is empty** (the option is disabled
  once it has a stroke).
- Backgrounds: blank, lined, grid, dotted. Each notebook has a default; a page's background can be
  changed at any time.

### Page menu
- Opened by a **long press with the finger only** (a long press with the stylus is ink).
- Entries: format (empty page only), background, insert a page before / after, duplicate, delete.
- Reordering pages: from a **thumbnail view** of the notebook. Page order uses fractional indexes
  (ADR 0001).

### Not in v1
- Extending a page (the page gains height and its content is displayed smaller so every page keeps
  its format on screen). The data model must allow it later.

## Tools

### Pen
- **Fixed width** (no pressure). Pencil and fountain pen with pressure come later.

### Highlighter
- Semi-transparent, **always drawn under pen ink**, even when drawn after it.

### Eraser
- Erases **whole strokes** it touches (pen and highlighter). Partial eraser comes later.
- Adjustable size.
- Option "highlighter only".

### Lasso
- Selection mode, as a lasso option: strokes **touched** by the lasso (default) or strokes
  **fully enclosed**.
- Actions on a selection: move, delete, copy / paste, recolor, **resize** (keeps proportions, 4
  corner handles) and **rotate** (a rotation handle; snaps to 0°, 90°, 180°, 270° within ±2°).
- Resizing also scales the stroke widths. A lasso option turns this off, so widths stay the same.
- Moved, resized, rotated and recolored strokes keep their place in the stacking order.
- A stroke moved past the edge of its page is cut at the edge.
- Resize, rotate and recolor delete the strokes and create new ones (strokes are immutable, ADR
  0001).

### Colors and widths
- Each of pen and highlighter has its own **favorite colors** and **favorite widths**, directly in
  the toolbar. Default: **4 favorites**; the number is a setting.
- **Double tap on a favorite** opens the editor to replace it: the color wheel for a color, a
  continuous slider for a width.

### Tool options
- **Double tap on a tool** in the toolbar opens its options:
  - pen, highlighter: exact width and color;
  - eraser: size, "highlighter only";
  - lasso: touched / fully enclosed.

### Ruler (optional)
- A setting (next to the number of favorites) adds a **ruler button** to the toolbar. Off by
  default.
- Tapping the button shows or hides a ruler on the page.
- One finger moves it, two fingers rotate it, handles at its ends make it longer or shorter.
- Graduated in **real page centimeters** (1 cm on the ruler = 1 cm on the printed page; it scales
  with zoom).
- Shows its **angle to the horizontal**; snaps to 0°, 45° and 90° within ±2°.
- A pen or highlighter stroke within about **3 mm of its edge snaps to a straight line** along the
  edge.
- **No ink under the ruler**: the stylus cannot draw in the area it covers.

### Not in v1
- Auto-corrected shapes, partial eraser, pressure tools.

## Input and gestures

- **Only the stylus draws.** Fingers scroll, zoom, open menus and run the gestures below. Drawing
  with a finger comes later.
- Pinch with two fingers to **zoom from 50% to 400%**; writing works at any zoom level.
- **Undo**: two-finger double tap. **Redo**: three-finger double tap. Undo / redo buttons in the
  toolbar too.
- **Scribble to erase**: a zigzag of at least 2 back-and-forths, tight or not, over ink deletes
  itself, every stroke it touches, and the dots and accents of the letters it erases. On by default;
  can be turned off in the settings. Undo restores everything.

### Stylus buttons
- Main button = **eraser**, second button = **lasso**.
- Default mode: **hold** (the tool is active while the button is held). Setting: **press** mode (a
  press activates the tool for one action; pressing again cancels before acting).
- After using a button, the app **always returns to the last tool chosen in the toolbar**, even if it
  was chosen while the button was held.
- A lasso selection **stays active** after the button is released: the stylus can then move,
  resize or rotate it; tapping outside clears it and the previous tool resumes.

## Toolbar

- Floating and horizontal. Two small grip areas, at its left and right ends, let the user drag it
  **anywhere**. Its position is remembered across sessions.
- Dropping it within about 1 cm of its default place (top center) snaps it back there.
- Content: back to library, undo / redo, pen, highlighter, eraser, lasso, ruler (if enabled), and
  the favorite colors and widths of the active tool.
- Later: resizable toolbar, and rotation by a long press without moving on the grip areas.

## Theme

- Light, dark, or follow the system (setting).
- Dark mode changes **everything**: the UI, the background between pages and the pages themselves.
- On dark pages, ink and background lines are shown with **inverted lightness** (black shows as
  white, dark blue as light blue; hues stay recognizable). This is display only: strokes are
  stored with their real colors and the **PDF export is always light**.

## Settings

- Number of favorite colors and widths.
- Show the ruler button in the toolbar.
- Stylus buttons: hold / press.
- Scribble to erase: on / off.
- Theme: light / dark / system.
- Default format and background for new notebooks.
- PDF export strokes: exact outline (default) / simple line.

## Saving and export

- **Automatic, continuous saving**; no save button. Each stroke is on disk within a second, so
  nothing is lost if the app is killed.
- **PDF export** of the whole notebook or of the current page, backgrounds included, in light
  colors. Saved in the tablet's **Downloads** folder, never over an existing file; the confirmation
  message has a button to share it (Drive, mail...).
- Strokes are exported as vector paths: their exact outline, or a simple line of constant width
  (setting).

## Success criteria

v1 succeeds only if, on the target tablet (90 Hz screen, active stylus):

- ink follows the stylus tip with no visible lag (front-buffered rendering, 90 Hz);
- a 100-page notebook opens in under 1 second;
- scrolling stays smooth (90 frames per second is the aim, about 80 is fine);
- no data is lost if the app is killed mid-stroke.

Open: the owner will complete this list.

## After v1, by priority

1. PDF import and annotation.
2. Google Drive sync.
3. Page extension (content displayed smaller, every page keeps its format).
4. Partial eraser.
5. Pencil and fountain pen with pressure.
6. Auto-corrected shapes.
7. Drawing with a finger.
8. Changing the format of a page that already has strokes.
9. Resizable toolbar, rotation by long press on its grips.
10. Other UI languages.
11. Search.
