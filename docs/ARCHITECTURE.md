# Architecture

Source of truth for the architecture of AndroidNotes. Agents read only the sections their task
touches. Lasting decisions also get an ADR in `docs/adr/`.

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
