# Network direct controls — approved mock v4

[Ngo The Linh's approved mock](za002-network-capability-v4.png) was selected explicitly by the
owner in ChatGPT on 2026-12-28 at 11:15:16 +07:00; the exact selection reference and PNG SHA-256
are in [approval.json](approval.json). This is a documentation-only design approval record,
not an implementation, proof of capability, deployment instruction or authorization to operate
a vehicle. The PNG is a two-theme illustrative presentation of the intended 1600×720 layout;
its outer raster size is 1680×2120. The rest of the mock is context, not approved UI scope.

## Approved design and interaction

- Three direct network icons in the top bar (Wi-Fi, mobile data/4G, airplane mode), each with
  an actual 64×64 dp intended touch target and fixed independent slot. Hide unsupported controls
  individually without moving the other controls. With no supported controls, render no direct
  controls; the existing passive network indicators remain.
- Enabled state uses color plus an intact glyph; disabled/off state uses a slashed glyph plus
  color treatment. Supported but locked controls retain position with a lock indicator and cannot
  be operated. The day and night layouts in the PNG illustrate these states; color alone is not
  the signal.
- Capability is established from authorized, read-only evidence: applicable API, legitimate
  permissions/role, required hardware/SIM and obtainable actual state. Unknown or missing
  support means hidden. Airplane mode is hidden unless a legitimate authorized OEM API is known.
  Current sideload ZA002 capability is **unverified**; the three-control rendering is hypothetical.
  Zero controls may be the correct outcome.
- Only an intentional user tap during freshly confirmed park can request a state change.
  Re-evaluate authorization at execution, and reflect confirmed system state rather than
  optimistic/fabricated success. If denied or unsupported, hide that control; no automatic retry,
  no unsolicited panel navigation, no active switching to probe permission, no continuous polling,
  root/shell, hidden API or permission/interlock bypass.

## Driver state matrix

| State | Supported controls | Unsupported/unknown controls | Activation |
|---|---|---|---|
| Freshly confirmed parked: P, zero speed, no reverse | Show in fixed slots, readable on/off state | Hidden individually | Explicit tap only, recheck fresh park at execution |
| Idling or not explicitly confirmed parked | Same supported slots with locks | Hidden | Disabled |
| Moving | Same supported slots with locks | Hidden | Disabled |
| Reverse or OEM camera/preview precedence | Lock network activation; do not interfere with preview | Hidden | Disabled |
| Unknown, stale or conflicting vehicle data | Same supported slots with locks | Hidden | Disabled |

No queued deferred action should become eligible merely because vehicle state later changes.
Maintain existing critical UI and OEM handoff precedence. If a requested transition is rejected,
do not claim state changed.

## Evidence and limits

- LOCAL: exact owner-approved scope above and unchanged artifact hash; [mock-first review
  procedure](../../engineering/review-fix-loop.md).
- EBS-UX-01 / EBS-UX-02 / EBS-COR-01 / EBS-RES-01: apply the existing
  [evidence-based review standard](../../engineering/evidence-based-review.md) and
  [quality gate](../../engineering/quality-gate.md). Verify actual touch bounds, semantics,
  visibility and day/night contrast, supported/unsupported/read-only state and gate transitions
  before approving any implementation. Fixed icon position in the mock is not ergonomic proof;
  no claim of reach, comfort or distraction measurement.
- SOURCE/HOST in this approval PR are limited to artifact equality, approval-record structure,
  documentation and existing gate tests. There is no production source change.
- SIM/PHYS: NOT RUN. No Android/device execution, capability probes, role/permission changes,
  vehicle controls, display installation or physical 10+ hour evidence is authorized or
  established by this record. The applicable implementation/release evidence and HOLD gates
  remain mandatory. Merge this docs-only record first, then begin a fresh implementation branch
  from that main with independent exact-head review. Any design beyond network v4 requires a new
  owner approval.
