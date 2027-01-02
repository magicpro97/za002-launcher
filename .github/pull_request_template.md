## Goal, non-goals and risk
<!-- Before coding: link plan, affected states and limitations. -->

## Resource contract
<!-- Owner/lifecycle, bounds/rate, cancellation, pressure, recovery, baseline/budget. -->

## Driver UX state matrix
<!-- PARKED / IDLING / MOVING / REVERSE / UNKNOWN/STALE; N/A with reason if not affected. -->

## Evidence (status | actual command/result or reason)
Unit: NOT RUN |
Build: NOT RUN |
Performance: NOT RUN |
Driver UX: NOT RUN |
Soak: NOT RUN |

<!-- Status: PASS, NOT RUN, or N/A. PASS needs actual evidence and revision; N/A needs a reason. -->
<!-- Only Performance, Driver UX and Soak may use DEFERRED | On-car <checklist for this gate>, file defects as GitHub issues. -->
<!-- Applicable off-car Unit and Build checks must PASS before merge. -->
<!-- Applicable missing evidence is HOLD. Physical test evidence is not inferred from an emulator. -->

## Review decision and remaining risks
<!-- Mandatory rubric: docs/engineering/evidence-based-review.md (EBS-1). For each finding include ID/severity, rubric rule ID and source/edition/section, exact head and location/measurement, scenario/repro, OBSERVED/INFERRED/HYPOTHESIS, expected vs actual, correction and regression verification/limits. For a clean review list applicable rubric IDs, scope/commands/results and exclusions. No taste-based findings, unsupported physical claims or invented evidence. -->
<!-- Do not confuse approval for source review with authorization to merge/release/install. -->

## Cross-review and mock-first gate
Implementer:
Cross-review: HOLD | <full head SHA> | <distinct reviewer session ID> | <actual review report>
UI change: NO | <why no visible or interaction change>
Mock approval: N/A
<!-- UI changes require YES and docs/mockups/<slug>/approval.json already merged in base before implementation. -->
<!-- Update relevant Markdown documentation in every PR. After any new commit, obtain fresh independent review and update the exact head SHA. -->
