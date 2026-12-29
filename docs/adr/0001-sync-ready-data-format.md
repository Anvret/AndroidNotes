# ADR 0001: a sync-ready data format, with no sync in v1

Status: accepted (2026-12-29), rule 3 amended the same day (trash purge)

## Context
V1 is fully local: no account, no server. A Google Drive sync is planned after v1. Changing the
storage format later would be costly (migrating every note), so the v1 format must already allow
merging two copies of the same notebook.

## Decision
V1 implements **no sync and no Google Drive call**. From the start, the data model follows these
rules:

1. **Global IDs**: every notebook, page, stroke and asset has a UUID generated on the device.
   Never an auto-increment ID as the business identity (Room may keep one internally, but it never
   leaves the database).
2. **Immutable strokes**: a stroke never changes once created. Erasing, moving or recoloring =
   deleting the stroke and creating one or more new ones (a partial erase splits the stroke).
3. **Soft delete**: each entity has `deletedAt` (tombstone). The only physical delete in v1 is the
   trash purge: a notebook deleted for more than 30 days is removed with its pages and files. This
   is safe while no other copy exists; sync will have to revisit it, so that a purged notebook does
   not come back from another device. Deleted pages and strokes of a live notebook are kept.
4. **Timestamps**: each entity has `createdAt`, `updatedAt` and `deviceId`, to resolve conflicts
   (last write wins for metadata, union of strokes for ink).
5. **Coordinates in page units**, independent of screen density and size (no screen pixels).
6. **Stable ordering**: page order and stroke z-order use a fractional index (a sortable string),
   not an integer position that would need renumbering.
7. **One file per page**: a page's strokes are serialized in one protobuf file carrying a
   `schemaVersion`. Room keeps the metadata (notebooks, pages, order). A page = one unit of sync
   and of conflict.
8. **Content-addressed assets**: PDFs and images are stored under their SHA-256 hash, so no
   duplicates and no name conflicts.
9. **No absolute paths** in the data: only IDs and hashes.

## Consequences
- A bit more work in v1 (UUIDs, tombstones, fractional indexes), but no migration when sync comes.
- Merging two versions of a page = union of strokes, minus the tombstoned ones. No complex merge
  algorithm. Undo can clear a tombstone: for the same stroke, the newest `updatedAt` wins.
- Storage grows with the tombstones of pages and strokes: fine in v1, to be purged later.
- Out of v1: Google sign-in, Drive API, conflict resolution, sync screen.
