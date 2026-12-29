# Architecture

Source of truth for the architecture of AndroidNotes. Agents read only the sections their task
touches. Lasting decisions also get an ADR in `docs/adr/`.

## Glossary

Use these names in code, docs and issues. A new domain term is added here before it is used.

| Term | Meaning | Not |
| --- | --- | --- |
| Library | The home screen listing the notebooks. | Home, Dashboard |
| Notebook | An ordered set of pages, with a title and a cover. | Note, Document, File |
| Page | One sheet of a notebook: a background plus its strokes. One file on disk (ADR 0001). | Sheet, Canvas |
| Background | What is under the ink: a paper template (blank, lined, grid) or a PDF page. | Template, Layer |
| Stroke | One pen-down to pen-up line, immutable once finished (ADR 0001). | Line, Path, Drawing |
| Input point | One stylus sample: position, pressure, tilt, time. A stroke is a list of them. | Point, Sample |
| Wet stroke | The stroke being drawn, rendered in the front buffer. | Live stroke |
| Dry stroke | A finished stroke, rendered in the multi-buffered layer and saved. | Committed stroke |
| Tool | What the stylus does: pen, highlighter, eraser, lasso. | Brush, Mode |
| Brush | A tool's settings: color, size, family. | Style |
| Asset | An imported file (PDF, image), stored under its SHA-256 hash. | Attachment |
| Tombstone | The `deletedAt` mark of a soft-deleted entity. | Deleted flag |

## Data model
See `docs/adr/0001-sync-ready-data-format.md`. Entities and file layout: not written yet.

## Ink pipeline
Not written yet: touch input → motion prediction → front-buffered rendering → committed stroke →
save.

## Modules and layers
Not written yet.

## Screens and navigation
Not written yet (see the Figma file linked in AGENTS.md).

## Not decided yet
- Ink engine details: `androidx.ink` renderer vs. a custom OpenGL renderer behind the front buffer.
- PDF import: `PdfRenderer` vs. PDFium.
- Gradle module split.
- Undo/redo model.
- Export and backup format.
