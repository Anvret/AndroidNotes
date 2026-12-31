# ADR 0004: import a PDF as a real PDF or as images

Status: accepted (2026-12-31); the library of point 6 waits for a prototype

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
