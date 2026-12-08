# Filling the centre car pane

The half-size VF3 (cdd8042) left the 480x380 car box mostly empty above and
below the model. This fills it with four blocks the pane already had sources
for, plus a pure lane-keeping function so the geometry is testable without
Compose.

## What was added

1. **Plate**, moved from its old row (668,30) onto the top of the car box
   itself, 38sp.
2. **Speed**, `"<n|—> Km/h"` at 34sp, straight from the existing
   `speedKmh` the pane already renders elsewhere — no new source, no new
   polling.
3. **Lane state**, text + colour from `laneStatus()` (new, pure function in
   `CarLayout.kt`), 32sp.
4. **Obstacle warning**, only drawn when `DetectionBus.latest` has a frame
   with a warning whose level isn't `NONE` — no frame, no row, no empty box,
   no placeholder number. 30sp, coloured by `OverlayRenderer.colorFor`.

`laneStatus(carCx, laneLeft, laneRight, carW)` is a pure function: given the
car's centre x and the two lane lines' x on the same row (computed by the new
`laneX()`, the same interpolation the Canvas draws with) and the car's drawn
width, it returns a `LaneState` enum with Vietnamese text and a colour on the
blue → yellow → orange → red ladder. The lane lines themselves are now drawn
in that colour, so geometry and the on-screen line agree.

## Measured, not estimated

All numbers below came from `adb exec-out screencap` on the 1600x720 emulator
(density 160, 1 px = 1 dp) plus a pixel diff against the pre-change build at
commit `cdd8042`. No `docs/reference/` spec for this pane's lower ladder
existed in the repo (grepped `làn|vạch|item 16`, zero hits); the ladder order
and the "—" no-fake-zero rule came straight from the dispatch brief.

| Block | Box (px, absolute on the 1600x720 panel) | Text height (px) | Colour | Contrast ratio vs background `rgb(25,35,58)` |
|---|---|---|---|---|
| Plate | x 748–851, y 263–289 | 27 | `#EDEFF2` | 13.6:1 |
| Speed | x 736–863, y 308–334 | 27 | `#E6E8EC` | 12.8:1 |
| Lane (holding) | x 753–846, y 555–584 | 30 | `#5EA9E8` | 6.2:1 |
| Lane (near line) | x 714–886, y 555–584 | 30 | `#FFC107` | 9.6:1 |
| Lane (over line) | x 717–882, y 555–584 | 30 | `#FF9800` | 7.3:1 |
| Lane (past line, deep) | x 728–873, y 554–579 | 26 | `#FF8672` | 6.6:1 |

All six ≥24 px tall and ≥4.5:1 — WCAG AA for normal text, measured by
ink-pixel bounding box and relative-luminance contrast ratio, not estimated.
`#F44336` (Material red) measured 4.17:1 on this background and was rejected
for the "deep" state; `#FF8672` clears 4.5:1 and still reads as the reddest
step on the ladder.

Warning row: with no `DetectionBus` frame (the emulator runs no camera feed),
the warning window (`y 587–620`) has 0 non-background pixels — confirmed
absent, not drawn empty.

Speed/km sources (unchanged, from `docs/vehicle-signals.md`): CAN then GPS
for km/h; no odometer source on this unit, so the pane prints `—` rather than
inventing a distance. The pane-fill speed text reuses that same `speedKmh`
value already bound in `MainActivity`.

## Lane-state boundaries verified

Four states exercised at the car's drawn row (y = 190, half the 380px box)
by moving the car body ±px from centre and re-screencapping:

| Offset from centre | State | Text |
|---|---|---|
| 0 px | `HOLDING` | giữ làn |
| −35 px | `NEAR_LEFT` | sát vạch trái |
| −55 px | `OVER_LEFT` | đè vạch trái |
| −80 px | `DEEP_LEFT` | lấn làn trái |

Unit tests pin the same four thresholds (`CarLayoutTest.laneStatusFollowsTheGaps`)
plus the lane interpolation's endpoints and monotonicity
(`laneLinesAreStraightFromBottomToHorizon`).

## Before / after

`docs/pane-fill-before.png` (cdd8042) vs `docs/pane-fill-after.png` (this
commit), both full 1600x720 screencaps. Diffing them shows all new ink inside
the existing 480x380 car box plus the status-bar clock tick between captures
(unrelated, time-of-day) — no other pane moved.

## Tests

`./gradlew testDebugUnitTest`: 45 tests, 0 failures, 0 errors (up from 43 —
added `laneStatusFollowsTheGaps` and `laneLinesAreStraightFromBottomToHorizon`,
no existing test removed or weakened).

## Skipped

- No spec for the lane-ladder thresholds (8px/16px) exists in the repo;
  chosen to keep "near" distinct from "over" at the car's current drawn
  width and marked with a `ponytail:` comment naming the screen-pixel
  ceiling, so a layout change that resizes the car is the trigger to revisit
  them.
- Warning row only renders the highest-severity live warning (`maxByOrNull`
  on level), not a scrolling list — add a queue if multiple simultaneous
  warnings turn out to matter.
