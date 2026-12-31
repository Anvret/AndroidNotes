# ADR 0006: backup as one file, restored by merging

Status: accepted (2026-12-31)

## Context
Android's backup is off, and uninstalling the app deletes the notes. Sync is not a backup: it also
spreads mistakes.

## Decision
1. A backup is a ZIP: a manifest (`backupVersion`, date, notebook and page metadata), the page files
   with their journal merged in, and the assets. Trash included; settings and thumbnails left out.
2. It is written in the folder chosen with the Android folder picker, under a temporary name, read
   back to check it, then renamed. No storage permission is needed.
3. The automatic backup runs in the background with WorkManager. It deletes only automatic backups,
   and only once the new one is checked. Backups made by hand are never deleted by the app.
4. Restoring uses the merge rules of ADR 0001 and 0005, in the same code as the sync (ADR 0007).
   - A notebook in the trash or purged since comes back as a copy with new IDs, so that no deletion
     mark can remove it again.
   - A page that cannot be read on the device is replaced by the one of the backup; the damaged file
     is kept aside.
5. A damaged backup, or one from a newer app, is refused before anything is changed.

## Consequences
- Ink erased since the backup stays erased in a notebook that still exists.
- The file is not encrypted: anyone who can open the folder can read the notes.
- If the folder is gone or full, the app says so; the previous backups are kept.
