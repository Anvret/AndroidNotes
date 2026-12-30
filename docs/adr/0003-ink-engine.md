# ADR 0003: androidx.ink as the ink engine

Status: accepted (2026-12-30), after the prototype of issue #2 on the tablet.

## Context
Ink latency is the top priority. The choice is between `androidx.ink` and a custom OpenGL renderer
behind the front buffer.

## Decision
- **Wet strokes**: `InProgressStrokesView` (`androidx.ink`), with predictions from
  `androidx.input:input-motionprediction`.
- **Dry strokes**: `CanvasStrokeRenderer`, in our own View, drawn into **bitmap tiles** on worker
  threads (see the results below), never kept as recorded meshes.
- **Hit testing** (eraser, lasso, scribble): `ink-geometry`.
- Stable versions only: ink 1.0.0, input-motionprediction 1.0.1. Ink 1.1.0 is still alpha.
- **Points are saved in our own protobuf format**, not with `ink-storage`: its documentation gives
  no guarantee that its format stays stable, and our files must outlive the library.

## Prototype: what must be checked on the tablet
Throwaway code, never merged. It decides whether this ADR is accepted.

1. The wet stroke follows the tip with no visible lag, and really uses the front buffer (the public
   documentation does not say so).
2. No flicker, gap or double draw when a wet stroke becomes dry.
3. A wet highlighter over pen ink looks acceptable: it is drawn above the pen until pen up, then
   goes under it.
4. Strokes are sharp and well placed at 50%, 100% and 400% zoom.
5. Scrolling stays at 90 frames per second over pages of 2,000 strokes.
6. `maskPath` clips wet ink at the page edges and under the toolbar.

## Results on the tablet (2026-12-30)
1. Pass: no visible lag, the stylus feels right.
2. Pass: no flicker at pen up.
3. Pass: the highlighter jump under the ink is accepted.
4. Pass: sharp at every zoom; 100% is the real size (a page measures 21 cm).
5. **Failed, then fixed**: with one `RenderNode` of stroke meshes per page and layer, a fast scroll
   through 5 pages of 2,000 strokes blanked every page until the next zoom (main thread frames of 1
   to 2 s). With 512 px bitmap tiles drawn on worker threads and a small preview per page, there is
   no blank page, the scroll is smooth, writing and zoom are instant.
6. Not needed: wet ink that crosses a page edge or the toolbar, then is cut at pen up, is accepted.
   No `maskPath`.

Also measured: ink hands over wet strokes at most every 500 ms (a constant of the library). It is
kept; saving still meets "on disk within a second".

## Consequences
- Far less code than a custom renderer, and geometry comes with it.
- Dry strokes cost a bitmap per tile: memory is bounded by a fixed number of tiles, not by the
  number of strokes. A zoom shows the preview, then sharp tiles.
- The data format does not change.
