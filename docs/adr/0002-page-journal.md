# ADR 0002: save strokes in an append-only journal per page

Status: accepted (2026-12-29)

## Context
ADR 0001 stores a page as one protobuf file. Rewriting it after every stroke gets slower as the
page fills up, while v1 requires each stroke to be on disk within a second (`docs/mvp.md`).

## Decision
1. A page has two files: `<pageId>.pb` (the page file of ADR 0001) and `<pageId>.journal` (the
   edits made since the page file was written). Page content = page file + journal replayed.
2. **One user edit = one journal record**, so an edit that deletes and creates strokes (lasso,
   scribble to erase) is saved completely or not at all.
3. A record is `length, CRC32, protobuf bytes`. It is appended, then synced to disk, on
   `Dispatchers.IO`. Pending records may be grouped into one sync.
4. **Compaction** merges the journal into the page file when the page is unloaded, the app goes to
   the background, or the journal passes 1 MB: write `<pageId>.pb.tmp`, sync, rename atomically
   over the page file, then delete the journal.
5. Replay is **idempotent** (strokes keyed by UUID, newest `updatedAt` wins), so a crash between
   the rename and the journal delete is harmless.
6. One writer per page: appends and compaction never run at the same time.

## Failure cases
- Incomplete or corrupted record: keep everything before it. Copy the journal to
  `<pageId>.journal.corrupt` before truncating it, unless only the last record is incomplete.
- Unreadable page file, or one whose CRC32 does not match (added 2026-12-30): never overwrite it.
  The page opens read-only with an error message.
- `schemaVersion` newer than the app: same, read-only.
- Write failure (full disk): the edits stay in memory, the write is retried, and a visible message
  stays on screen until it succeeds.

## Consequences
- The cost of saving a stroke does not depend on the size of the page.
- Sync will exchange compacted page files only; the journal is local.
- Rejected: rewriting the page file per stroke (slow on full pages), strokes in Room (contradicts
  ADR 0001).
