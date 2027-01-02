# PR 2: 3D Touch-Orbit Surround View (Sculta Build-Time Assets) & Startup Around-Car Check

## 1. Architecture Overview (Zero Runtime 3D Engine Overhead)

Following PR #75 (`docs/cam360-bev-and-front-rear-adas.md`), PR 2 delivers the 3D Surround View Orbit mode and Startup Around-Car Check while keeping the ZA002 runtime lightweight:

1. **Build-Time 3D Assets via Sculta (`tools/sculta/` → `app/src/main/assets/3d/`)**:
   - **No Sculta runtime** is bundled on the head unit. All `.glb` assets are deterministically built at build-time with `npx sculta-3d` (watertight manifold meshes, `WT=ok NM=0 B=0`):
     - `app/src/main/assets/3d/vf3_body.glb` (~36 KB): VinFast VF3 3D model to exact real-world dimensions (**3190 × 1679 × 1622 mm** — boxy SUV stance, white roof cabin, dark tinted glass, block mirrors, black rugged cladding/bumpers, 4 wheels + rims, emissive headlights & red taillights).
     - `app/src/main/assets/3d/surround_bowl.glb` (~29 KB): Open 3D surround hemisphere/bowl (`r = 0..2.8 m` flat floor curving smoothly up to `r = 5.2 m, z = 2.1 m`) for 4-camera OES live projection.
     - `app/src/main/assets/3d/ultra_close_ring.glb` (~13 KB): Glowing `<50 cm` ultra-close warning perimeter ring around the VF3 footprint (`2.68 × 4.19 m`).
   - Reproducible Sculta-Pipe source scripts live in `tools/sculta/`:
     - `tools/sculta/vf3_body.sculta`
     - `tools/sculta/surround_bowl.sculta`
     - `tools/sculta/ultra_close_ring.sculta`
     - `tools/sculta/vf3_360_scene.sculta` (combined inspection scene)

2. **Runtime OpenGL ES 2.0 Loader & 3D Orbit (`detect/gl/`)**:
   - `GlbMeshLoader.kt`: Pure-Kotlin glTF 2.0 Binary (`.glb`) parser (zero external 3D engine dependency) extracting positions, normals, UVs, indices, and PBR base/emissive colors.
   - `TouchOrbitController.kt`: Pure-Kotlin 3D orbit camera with yaw/pitch drag, exponential inertia/fling damping, zoom clamping, and smooth one-tap snap back to 2D top-down view (`pitch = 88°`).
   - `Camera3dOrbitShaders.kt` & `Camera3dBowlRenderer.kt`: Uploads `.glb` meshes to GLES VBO/IBO once on the GL thread, projects the 4 live OES camera streams (`FRONT`/`REAR`/`LEFT`/`RIGHT`) onto the 3D bowl reusing `dewarpUv()` and `uQuadRoi[0..3]` from PR #74/#75, and renders the VF3 model + pulsing `<50 cm` alert ring.

3. **Startup Around-Car Check (`camera/StartupAroundCarCheck.kt`)**:
   - Automatically opens the 360° / 3D surround view on launcher cold boot / screen-on when in Park (`P`) or low speed (`<= 10 km/h`).
   - Highlights `<50 cm` ultra-close obstacles and holds open past the default 12 s window while a `<50 cm` alert remains active at low speed.
   - Auto-dismisses when speed exceeds `15 km/h`, when the driver taps Close, or on timeout.
   - **Absolute Safety Priority**: Yields immediately to Reverse gear (`R`) or OEM 360 handover (`Stock360Handover`).

---

## 2. Multi-Angle Visual Inspection Renders (Sculta)

| 4-View Orthographic + Isometric | 3D Isometric Orbit View | Top-Down 2D Bird's-Eye View |
|---|---|---|
| ![4-View Quad](cam360-3d-renders/vf3_360_quad.png) | ![3D Iso](cam360-3d-renders/vf3_360_iso.png) | ![Top-Down](cam360-3d-renders/vf3_360_top.png) |

VF3 standalone 4-view proportion check:
![VF3 Standalone Quad](cam360-3d-renders/vf3_body_quad.png)

---

## 3. Shift-Left Evidence & On-Car Verification Checklist

- **Automated Host/CI Gates**:
  - `:app:testDebugUnitTest` (`GlbMeshLoaderTest`, `TouchOrbitControllerTest`, `StartupAroundCarCheckTest`, plus all existing tests)
  - `:app:lintDebug`
- **Deferred On-Car Gates (Tracked as GitHub Issues)**:
  1. **Performance (UIS8581A GPU/Frame Time)**: Verify 3D bowl + VF3 VBO/IBO pass sustains target frame rate without thermal throttling during 3D touch-orbit drag.
  2. **Driver UX (Touch-Orbit & Snap-to-2D)**: Verify smooth yaw/pitch drag, inertia settle, one-tap snap to 2D top-down, and legibility of the `<50 cm` pulsing ring in sunlight/night.
  3. **Soak & Reverse Handover**: Verify cold-boot / screen-on Startup Around-Car Check auto-launches in `P` / `<= 10 km/h`, auto-dismisses `> 15 km/h`, and yields instantaneously to Reverse `R` / `Stock360Handover` across repeated cycles.
