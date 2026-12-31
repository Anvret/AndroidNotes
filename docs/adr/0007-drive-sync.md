# ADR 0007: Google Drive sync, one file per device

Status: accepted (2026-12-31); points marked (P) are to be confirmed by a prototype

## Context
V2 syncs a person's notebooks between their devices, without a server of ours. Two devices can write
at the same time, and Drive is not assumed to protect a file from that (P).

## Decision
1. **Place**: the hidden app folder of Drive (`drive.appdata`, a non-sensitive scope). Sign-in with
   the Google Play Services authorization API, background work with WorkManager; HTTP without a
   Drive library. All of it in a new package, `sync`, the only one that uses the network.
2. **One writer per file**: a device writes only its own files and reads those of the others.
   Nothing can be overwritten by another device.
   - `<notebookId>.<deviceId>.notebook`: the notebook row and its page rows
   - `<pageId>.<deviceId>.page`: the compacted page file, as this device knows it, merges included
   - `asset.<sha256>`: shared, never changed
   - `<notebookId>.purged`: deletion mark, kept forever
3. **Merge**, the same code as a restore (ADR 0006): union of strokes, images and rows by ID; for the
   same ID, the newest `updatedAt` wins, then the greater `deviceId` of the writer. The order in
   which files arrive never changes the result.
4. **Deletions**: only a `deletedAt` or a purge mark deletes. A file missing from Drive is never a
   deletion: it is sent again.
   - A notebook or page whose ink is newer than its `deletedAt` comes back.
   - A purge mark beats everything. A synced notebook is purged after 30 days only once a sync has
     succeeded since; emptying the trash by hand acts at once and sends the mark later.
5. **Open pages**: a received change goes through the single page writer of ADR 0002, when no stylus
   or finger is down. It is not in the undo history.
6. **Local state** (Room, never sent): for each notebook, its account and whether it is synced; for
   each file, what was last sent and received.
   - A notebook belongs to one account. Signing in with another one asks which notebooks to move to
     it; nothing is sent before the answer.
   - Deleting the notebooks at sign-out writes no `deletedAt` and no purge mark.
7. **Little traffic**: only changed pages, once a notebook is left; the changes feed of Drive to find
   what to read (P); random delays in the background, and growing ones after a refusal.
8. Pages this app can only read (damaged, newer version) are neither sent nor merged.

## Consequences
- A page takes one file per device on Drive. Assets are stored once.
- `updatedAt` depends on the clocks of the devices: a wrong clock can make an older title win. Ink is
  not lost, as strokes are never replaced.
- If the user removes the app from their Drive, Google deletes the folder. The notebooks stay on the
  devices and are sent again at the next sign-in.
- Background sync works only while Google gives a token without asking the user (P); otherwise the
  library icon asks to sign in again.
- ADR 0001 rule 3 is completed by point 4.

## Tests that must exist
Merges in any order and repeated give the same result; sync interrupted at each step; deleted here
and written there; purged then written offline; account change; Drive full, refused or emptied.
