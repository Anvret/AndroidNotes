# ADR 0004: import a PDF as a real PDF or as images

Status: accepted (2026-12-31); the library of point 6 is proposed below and waits for the owner's OK

## Context
V2 imports PDFs to annotate them (`docs/v2.md`). The v1 export draws every page into a new, empty
PDF with `PdfDocument`, which cannot open an existing file: an imported page would become a picture.

Checked in the Android SDK 37.1: `PdfRenderer.Page.addPageObject` with `PdfPagePathObject`, then
`PdfRenderer.write`, add vector paths to an existing PDF. They need Android 16 QPR (36.1) or SDK
extension 18; the tablet has 24. No public API was found to assemble, reorder or drop pages.

## Decision
1. Two modes, chosen at import: **real PDF** (the export keeps the original page and adds the ink)
   and **images** (each page is stored as a picture, at 200 dpi unless the prototype shows better).
2. The imported file is an asset, `files/assets/<sha256>`, written completely before any row refers
   to it. The whole PDF is kept even if only some pages are imported.
3. New columns of `page`: `widthMm`, `heightMm`, and `sourceHash?`, `sourceKind?` (PDF, IMAGE),
   `sourcePageIndex?`. The size columns are the truth. `format` gains `CUSTOM`. The migration fills
   the size from the format.
4. `page_asset` (page ID, hash) lists the assets a page uses, images of ADR 0005 included. A row is
   added before the asset is used. The trash purge deletes an asset when no row names it.
5. PDF pages are drawn by one worker per document into the tiles of the dry layer. Nothing of it
   runs on the ink path or the main thread.
6. A notebook can mix handwritten and imported pages, so its export must assemble pages. The owner
   accepts a free open source library for this. The prototype proposes one; its name, license and
   size need the owner's OK before it is added.

## For the prototype
- Speed and sharpness of `PdfRenderer` at 400% zoom, memory on a 100-page PDF.
- Export of a mixed notebook: text still selectable, links still working, rotated and cropped pages
  right, ink at the right place, highlighter transparent and under the pen.
- What to do on a device without the Android API above: the library alone may cover every case.

## Consequences
- The backup and the sync carry the assets.
- A missing asset shows a placeholder; the ink of the page still works.

## Prototype results
From #90, branch `chore/90-pdf-prototype` (never merged). State of 2026-12-31. **Nothing has run on
the tablet yet.**

### Proposal, waiting for the owner's OK
**PdfBox-Android 2.0.27.0** (`com.tom-roush:pdfbox-android`, Apache 2.0), without Bouncy Castle.
Runner-up: OpenPDF 2.0.7 (MPL 2.0 or LGPL 2.1).

| | PdfBox-Android | OpenPDF 2.0 |
| --- | --- | --- |
| Made for Android | yes | no: needs a hand-written `java.awt.Color`, never tried on a device |
| Maintenance | release 2023-01-02, last commit 2023-12-29 | release 2026-12-13; 2.0 is an old branch, 4.0 needs Java 25 |
| APK, not minified as today | +3.58 MB | +2.26 MB |
| APK, minified with R8 | +1.82 MB | +0.97 MB |
| 100 scanned pages, 93 MB, on the PC | 0.8 s in a 48 MB heap | 0.6 s in a 48 MB heap |

- Both are pure Java: no native code, no permission added. They contain code that can open a URL,
  which the export never calls.
- Its weakness is maintenance. The fork `T8RIN/PdfBox-Android` 2.0.37 (2026-12-28, one maintainer,
  JitPack only) passes the same tests without a change in our code: it is the way out.
- Apache lists no vulnerability of the PDFBox library for 2.0.27, only two in its examples. Bouncy
  Castle 1.72, its dependency, has known ones: it is excluded (it also weighs 4.3 MB minified) and
  only certificate encryption, refused anyway, needs it.
- Rejected: iText (AGPL: the whole app would have to be under it once given to somebody), PDFium
  (`FPDF_ImportPages` lost the links between pages; needs our own native code), qpdf (no Android
  build, needs our own native code), KitePDF (7 months old).
- Android alone adds ink to one PDF, but assembles nothing: it cannot export a mixed notebook. The
  library covers every case, so the Android API is not used.

### Verified on the PC, with both libraries
The export is read again with MuPDF, pypdf and PDFium by `scripts/check_pdf_export.py`.
- Text selectable; web links, links to a page and to a name go to the right page of the new file. A
  link to a page that is not exported is removed.
- Ink at most 0.14 mm from its place (about one pixel of the check) on pages with `/Rotate` 0 to
  450 and -90, a crop box away from the origin or larger than the page, and `/UserUnit` 2.5.
- Highlighter half transparent, over the page and under the pen. The same page twice keeps its own
  ink. A filled form field still shows.
- A wrong table of objects is repaired. Passwords, for opening or for changing, are detected.
- Not kept: the bookmarks of the original. The seal of a signed PDF cannot survive a change.

The library only copies pages, adds one content stream and writes. The place of the ink
(`PdfPageBox`) and its operators (`InkContent`) are our own code, so the library can be replaced.

### Images mode
Proposed: **300 dpi in WebP, quality 90**, instead of 200 dpi. The app opens at real size and the
screen has 274 ppi, so 200 dpi is already enlarged at 100% zoom and 300 dpi is not. A text page
takes 0.27 to 0.41 MB at 300 dpi in WebP, against 0.34 to 0.49 MB at 200 dpi in JPEG; a scan 1.5 MB
against 1.3. A decoded page takes 33 MiB of memory instead of 15: only parts of it should be decoded.

### To measure on the tablet
Display speed and sharpness at 400%, scrolling, memory on 100 pages, both exports, the behaviour of
`PdfRenderer` on damaged, protected, rotated, cropped and `/UserUnit` files.
All calls of `PdfRenderer` share one lock in Android 37 (`PdfProcessor.sPdfiumLock`), so one worker
per document (point 5) is enough, and two open documents slow each other down.
