# Pane-status v1 + REC v1.1 implementation acceptance (not runtime proof)

This record accompanies the exact separately approved [v1](../pane-status-protection-v1/approval.json)
and [v1.1 R2](approval.json) artifacts. Their original README wording and exact bytes are preserved.
v1.1 supersedes only REC/central/thermal geometry stated in v1; all other v1 authority and
state constraints remain. Implementation must use the v1.1 approval path in the PR gate and
the independent reviewer must also verify the v1 record and both unchanged artifacts.
No R1 draft is authorized.

- EBS-UX-01/02, EBS-COR-01: supplement geometric bounds and semantics with *actual*
  touch dispatch in a parked emulator fixture or separately authorized stationary bench.
  For both left and right foreign-pane focus, REC Stop must invoke only stop exactly once
  and not climate; the eligible climate target invokes only climate once and not stop,
  retaining existing thermal precedence. Compare identical synthetic state to base.
  Assert same latched profile, pane rect and target bounds across REC OFF→ON, transient
  status reveal/return, IME and focus transitions. Keep other OEM, reverse, system-alert,
  modal and lifecycle priorities; do not test through manual operation by a driver.
- EBS-UX-01/02, EBS-COR-01: positive actual supported route/geometry evidence and every
  reachable camera/ADAS/quad demand state are prerequisites for the profile. Validate
  identical calibration preview versus HOME normalized transforms/crop and warning
  visibility, overlay ownership and targets, day/night and locale/font extremes. Current
  fixed aspect assumptions do not establish candidate fit; if any reachable state or
  actual bound is unknown or unfit, do not admit a new candidate. Do not crop away safety
  content or otherwise degrade an essential function for optional panes.
- EBS-COR-01, EBS-ARCH-01: one own-window bounded recovery owner across all current
  trigger/launch paths, recheck gates at dispatch, one deadline, cancellation on loss of
  authority. No automatic retry, deferred action, global policy writer, foreign control,
  hidden API, permission/role acquisition or fake/masked system bars.
- EBS-RES-01/PERF-01/SOAK-01 and quality gate: exact head tests/lint/build and independent
  cross-review before merge; physical evidence remains unestablished. Use only existing
  consent-controlled, bounded categorical diagnostics and documented physical deferral
  rules; no real-car operation, install, release or deployment follows design approval.

The supplied `check_geometry.py` is a **HOST schematic arithmetic** check only. Running
`python -B docs/mockups/pane-status-protection-v1-1/check_geometry.py` on the approved
source returned PASS for four schematic cases and five overlap counterexamples, including
the R1 thermal sibling defect corrected in R2. It does not measure Android/Compose,
actual text width, touch dispatch, renderer/camera fit, device support, or driving safety.
The two mock records contain actual approval receipts; no result is asserted for the
future implementation.
