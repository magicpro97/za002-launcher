# Car model at half the previous display size

Base: `integration` @ `5b9848f` (branch `carmodel`). Every number below came from a command run in
this branch on `emulator-5554` (1600x720 override, density 160, so 1 px = 1 dp); nothing estimated.

The five `vf3_model_*.webp` assets are untouched: same bytes, same 512x495, same alpha. Only the
rectangle the photo is drawn into changed.

## Measured on screen

Method: the photo rect is the bounding box of every pixel that differs between the launcher
screenshot and the same build with the `Image` call removed (temp build, reverted before commit —
`ContentScale.Fit` letterboxes, so a plain colour mask would miss the transparent edges). The body
box is the `PIL` mask of the yellow paint (`r>150, g>110, b<110, r-b>70, g-b>50`) inside the car pane.

| | before | after | ratio |
|---|---|---|---|
| photo rect, px (w x h) | 393 x 380 | 197 x 190 | 50.1% x 50.0% |
| photo rect, bounds | x 604..996, y 255..634 | x 702..898, y 350..539 | |
| photo rect centre | (800, 444.5) | (800, 444.5) | unchanged |
| car body (yellow paint) bbox, px | 391 x 278 | 195 x 138 | 49.9% x 49.6% |
| painted area, px² | 149,340 | 37,430 | 25.1% (= half in each dimension) |

Aspect is unchanged (512:495 -> 393:380 before, 197:190 after): `ContentScale.Fit` inside a half-size
box, never a stretch.

## What changed

| file:line | change |
|---|---|
| `app/src/main/java/com/magicpro97/za002launcher/MainActivity.kt:1747` | new `private const val CAR_PHOTO_SCALE = 0.5f` |
| `app/src/main/java/com/magicpro97/za002launcher/MainActivity.kt:1770` | `Modifier.fillMaxSize()` -> `Modifier.fillMaxSize(CAR_PHOTO_SCALE).align(Alignment.Center)` |

The pane is still `Home.CAR = 480` wide with the car box `Modifier.at(0, 255, Home.CAR, 380)`
(`MainActivity.kt:155`, call site `MainActivity.kt:766`). The area the car no longer covers is left
as pane background with the two lane lines running through it: that is the smallest possible change
(one constant, one modifier) — widening a neighbour pane instead would mean touching the fixed
1600x720 column arithmetic in `AppPane` and re-laying out every pane on the row for no extra
information. Deliberate choice, recorded here.

## No overlap after the shrink

Lane-line core pixels (colour `0xFF3E82C4`) on the after build: x 688 and 910 at y 350 (the car's top
edge), x 635 and 963 at y 539 (its bottom edge). The photo rect is x 702..898, so the car sits inside
the lane corridor with 14 px clearance left and 12 px right at the tightest row, and the corridor
widens below. Nothing else shares that band: gear letter y 200..252, battery/range row y 222..244,
model/colour chips y 640..664, plate y 668..698.

## Assets, byte for byte unchanged

| file | bytes before | bytes after |
|---|---|---|
| `vf3_model_yellow.webp` | 36,568 | 36,568 |
| `vf3_model_white.webp` | 32,854 | 32,854 |
| `vf3_model_blue.webp` | 34,172 | 34,172 |
| `vf3_model_red.webp` | 34,676 | 34,676 |
| `vf3_model_black.webp` | 31,808 | 31,808 |
| total | 170,078 | 170,078 |

Not re-encoded: at 197 px on screen the 512 px asset is over 2x density, so it still has resolution to
spare — re-exporting it would only trade bytes for no visible change, which the owner ruled out.

## Evidence

- `docs/car-model-display-before.png` — 1600x720, photo at full box size (393x380).
- `docs/car-model-display-after.png` — 1600x720, same state, photo at half (197x190).
- `./gradlew testDebugUnitTest` — BUILD SUCCESSFUL, 43 tests, 0 failures, 0 errors, 0 skipped.
