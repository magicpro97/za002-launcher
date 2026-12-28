# Network direct controls — approved mock v5

[Exact owner-approved visual mock](za002-network-capability-v5.png) was explicitly selected
by Ngô Thế Linh on 2026-12-28 at 11:35:46 +07:00. The selection reference and artifact
SHA-256 are in [approval.json](approval.json). This record supersedes the network layout
in [v4](../network-capability-v4/README.md) only; v4 remains immutable as historical approval.
The surrounding day/night UI is illustrative context, not new scope. This is design approval,
not implementation or authorization to operate, deploy or test on a vehicle.

## Layout contract

- Fixed independent 64×64 dp Wi-Fi, mobile data (4G glyph denotes preference, not radio mode),
  and airplane slots with 8 dp gaps; unsupported/unknown controls hidden individually without
  moving the surviving controls. Icon slash plus color and lock treatment remain as in v4.
- Pin the existing Activity Center bell to its right edge. Preserve real REC and unread count
  (up to 99+), semantics, pulse and activation behavior. Reserve a stable width B large enough
  for the worst measured REC/count label at supported locale/font scales; **96 dp in the mock
  is illustrative, not a measured or mandatory width**. Do not replace the label with a dot,
  shrink or clip it, or shrink hit targets. Clock and date retain existing content, size and
  behavior. No unrelated header or panel change is approved.
- With zero capability, preserve the original passive-indicator layout. During moving or
  otherwise unconfirmed park, if capability becomes unavailable, hide that control immediately
  but hold the reserved group/slot geometry until freshly confirmed parked; do not relocate
  other controls while driving. If all support is lost, return to the original layout only
  when freshly confirmed parked. If measured text/geometry cannot fit, use the original safe
  layout rather than introducing overlapping, clipped or undersized controls.

### Source evidence for the revision

At base `9d36a2d4eef4d15272ff89a59a5347e80e75e685`, `domain/Home.kt` defines a
464×64 dp grid header, and `ui/HomeScreen.kt` StatusStrip uses 8 dp outer horizontal
padding and 8 dp gaps. `activitycenter/NotificationCenter.kt` caps unread at 99+.
The original bell is minimum 64 dp; with REC/count, its required width is
24 (outer padding) + 22 (glyph) + 6 (gap) + 12 (badge padding) + measured text width,
i.e. 64 + text width. The v4 raster's 64 dp bell would conflict with every nonempty
badge. Available interior width is 448 dp. Three 64 dp slots, four 8 dp gaps and
bell width B leave 224 − B dp for the clock; without controls the original row leaves
384 − B dp for the clock. With illustrative B=96 only, the new clock width is 128 dp;
grid-local bounds are clock x8..136, Wi-Fi x144..208, data x216..280, airplane
x288..352, bell x360..456 (all dp). Actual Compose measurement of text, fonts, font
scale and hit targets must validate these bounds or use the approved fallback.
These are SOURCE geometry calculations, not measured Compose or physical evidence.

## Capability, driver state and failure matrix

Apply [capability-first](../../engineering/capability-first.md) independently to each
control, using public documented or explicitly authorized OEM APIs and read-only evidence.
No active write to discover capability, no unauthorized role/permission acquisition,
hidden API, shell/root, bypass or fabricated state. Airplane remains hidden without
an established authorized writer. Unknown/denied access or unreadable state is unavailable.
No device or ROM-specific assertion is established here.

| State | Visibility and geometry | Activation |
|---|---|---|
| Fresh real confirmed park (P + zero speed, no reverse) | Show supported slots, hide unsupported; original layout if zero support or insufficient space | Explicit tap only; recheck actual authorization and fresh park at execution |
| Idling, moving, stale/conflicting/unknown park | Supported slots stay fixed, locked | Disabled |
| Reverse or OEM preview precedence | Preserve OEM/camera priority; no optional interference | Disabled |
| Permission/capability lost while fresh parked | Hide affected slot immediately, preserve remaining positions; original layout if no support | Disabled for unavailable control |
| Permission/capability lost while moving/unconfirmed | Hide affected control immediately; reserve its empty slot/group until fresh confirmed park, including all lost | Disabled |
| Fake/test parked signals | Preview only, fake backend; no actual write | No real activation |
| Rejected or unconfirmed action | Never show invented on/off success; unavailable controls hide independently | No automatic retry, deferred action, or unsolicited navigation |

When capability becomes available, evaluate via bounded lifecycle/event observation,
not continuous polling. Preserve park expiry and OEM handoff; a read-only observation
is not proof a write succeeds. Confirm actual system state after each authorized tap.

## Required verification, not yet performed

EBS-UX-01 / EBS-UX-02 / EBS-COR-01 / EBS-RES-01: before implementation acceptance,
verify actual Compose clock/longest Vietnamese date and REC/1/99/99+ widths at supported
locale/font scales, stable bounds for each independent slot and bell, touch bounds,
day/night contrast, localized accessibility semantics including on/off/locked and hidden
controls not focusable, zero-capability and insufficient-space fallback, and revocation
during moving followed by fresh park. Verify teardown, bounded event-driven work,
no active discovery writes, actual authorization and rejection/confirmation behavior using
fake backend and applicable source/JVM/simulator evidence.

This documentation-only approval provides LOCAL artifact integrity and SOURCE layout reasoning.
No runtime, Compose, Android, simulator or physical-device measurements are claimed.
The [quality gate](../../engineering/quality-gate.md), including physical UI/performance
and 10+ hour evidence, remains HOLD for implementation. Merge this record first,
then begin a fresh implementation branch and independently review the exact head.
