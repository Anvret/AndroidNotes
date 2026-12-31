# ADR 0005: images are page elements, last write wins

Status: accepted (2026-12-31)

## Context
V2 places images in a page (`docs/v2.md`). Strokes are immutable (ADR 0001), so moving one replaces
it. An image is moved, cropped, locked and reordered often, and it stays the same object.

## Decision
1. The page file and the journal record gain `images`. The `schemaVersion` becomes 2. Version 1
   files are read as they are and written as version 2 at their next compaction.
2. An image has `id`, `deviceId`, `createdAt`, `updatedAt`, `deletedAt?`, `orderKey`, the hash of its
   asset, its center, width and height (micrometers), its rotation, its crop (fractions of the whole
   image) and `locked`.
3. An image is **not** immutable: a change writes its whole new state in one journal record. Between
   two states, the newest `updatedAt` wins, then the greater `deviceId`.
4. Undo writes the previous state with a new `updatedAt`. A lasso move of strokes and images is one
   edit, so one record.
5. Drawing order: background, images by `orderKey` then `id`, highlighter, pen.
6. A stroke gains an optional `opacity` (0 to 255), for the highlighter. Absent: the opacity of its
   `brushVersion`.

## Consequences
- Two devices that change the same image at once keep only the latest change.
- An app of version 1 opens a version 2 page read-only (ADR 0002).
- A page with an image has a page file or a journal, so it already counts as a page with content.
