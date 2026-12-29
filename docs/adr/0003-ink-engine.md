# ADR 0003: androidx.ink as the ink engine

Status: proposed (2026-12-29). Accepted once the prototype below passes on the tablet.

## Context
Ink latency is the top priority. The choice is between `androidx.ink` and a custom OpenGL renderer
behind the front buffer.

## Decision
- **Wet strokes**: `InProgressStrokesView` (`androidx.ink`), with predictions from
  `androidx.input:input-motionprediction`.
- **Dry strokes**: `CanvasStrokeRenderer`, in our own View.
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

## Consequences
- Far less code than a custom renderer, and geometry comes with it.
- If 1 or 2 fails: custom renderer on `androidx.graphics:graphics-core`. If only 5 fails: keep ink
  and cache dry strokes in bitmap tiles. The data format does not change in either case.
