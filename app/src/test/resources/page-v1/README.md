# Page files and journals written by version 1

Never regenerate or change these files: the notes of the owner are in this format.

- `page.pb`, `page.journal`: first samples (#3, #34), read by `PageCodecTest`.
- The others were written on 2026-12-31 by the unmodified code of commit `1e07e08`, the last one of
  version 1, from a separate copy of it. For each entry of `Version1Samples.kt`, a
  `JournalStrokeRepository` on a real folder got the `compacted` edits, then `compact`, then the
  `journal` edits, and version 1 itself read the result back as the expected strokes.
  - `interrupted-compaction`: the disk failed between the rename of the page file and the deletion
    of the journal, so the edits are in both.
  - `truncated.journal`: one more edit was saved, then its record was cut in the middle.

`Version1FilesTest` reads them, then writes in the same pages and compacts them.
