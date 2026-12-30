# Continuous source review → fix → independent review → verified merge

Mandatory for every repository change, including tooling, documentation and test-only changes. Every discovery and cross-review uses the [evidence-based review standard](evidence-based-review.md): applicable stable rubric IDs, exact revision, relevant source/version/scope, observed vs inferred vs hypothesis, reproducible scenario, severity/impact and regression verification. No preference-only findings or presumed physical results. A green status alone is not authorization to release or deploy; merge only within the owner's explicitly authorized scope. No agent self-approves.

## Loop

1. **Discover:** start from current main and existing open PRs/issues; prioritize confirmed bugs by impact: safety/driver attention, crashes/ANR, memory/resource growth, performance, then maintainability. Record exact source location, reproducible evidence or a stated verification gap, severity, and affected states. Avoid duplicate work and speculative refactors.
2. **Plan:** choose one small, reversible issue per branch. Define acceptance criteria and regression test before code, including the [capability-first checklist](capability-first.md) for every new or changed feature. For UI-facing work, stop here and follow the mock gate below. Update relevant docs in this same change; explain behavior/risk/proof, not generic filler.
3. **Fix:** implement on a fresh branch, run tests from [quality gate](quality-gate.md), add before/after evidence, and commit. Keep unrelated changes out. Never loosen budgets, checks, assertions or safety constraints to make a fix pass.
4. **Cross-review:** a different agent or human, with an independent session, reviews the complete diff against main, exact head SHA, acceptance criteria, regression tests, docs and applicable performance/driver UX/soak evidence. Report findings with file/line, severity, evidence, suggested correction, and PASS or HOLD. The implementer cannot serve as reviewer. A clean report must state scope and checks, not just "LGTM." Put the finding summary and review run/report link in the PR body. Under the 2026-12-29 owner directive, verify each [DEFERRED physical check](quality-gate.md#pr-evidence) includes a concrete on-car plan and GitHub issue commitment. The solo owner tests on their VF3 and files defects. Only Performance, Driver UX and Soak can be deferred for merge. Never infer physical PASS or defer applicable Unit, Build, lint, skill integrity, UI mock approval or independent exact-head review.
5. **Fix/re-review:** resolve every valid finding, add a regression test and update docs. Any subsequent commit invalidates prior review; get a fresh independent review on the new exact head. Disputed findings or unverifiable high-risk conditions stay HOLD pending owner decision. Do not rewrite the review record or lower severity just to merge. Limit a cycle to three review/fix rounds; then HOLD with the blocker rather than endlessly churn.
6. **CI:** wait for the PR evidence gate and every applicable CI job on the current head to finish successfully. Android job may be skipped only for policy/docs/tooling with no Android effect; test-only Android changes and changes to the Android CI workflow itself must also run and pass the Android job, including simulator tests and baseline-profile compilation. The build can run with incomplete evidence to supply preliminary CI results, but a failed evidence gate blocks merge. Reject stale green checks, pending/failed/cancelled/skipped applicable jobs, conflicts, hidden evidence and unapproved mock. A green gate only validates the declared record, not the actual correctness of reviewer or measurement claims.
7. **Merge:** when scope is authorized, all genuine review findings are resolved, exact-head cross-review is PASS and CI is green, merge that exact SHA without force or bypass. Recheck main and verify the merge. Do not auto-release, install on the ZA002, or drive the car for tests. If base changes, update the branch to current main, retest and re-review; the gate requires the target base to equal the merge base.
8. **Repeat:** after merge, inspect fresh main for the next highest-priority actionable issue. If no reproducible actionable issue, hardware evidence is required, or pending UI approval blocks the next item, report clean/HOLD and stop that batch. Continue independent non-UI items when safe; do not make risky changes solely to keep the loop busy.

## Mock-first UI change

Before any UI implementation or interaction behavior change, create a visual mock and user-flow/state matrix (parked, idling, moving, reverse, stale). Show the owner the exact mock with day/night and 1600×720 context, touch target sizes, and interruption behavior. Obtain explicitly recorded owner approval of that exact mock and scope; an agent review, silence, old approval or approval of another mock is not consent.

Record the approved artifact (PNG/SVG/HTML/etc.) and approval JSON in `docs/mockups/<slug>/` on a **separate docs-only PR** with cross-review and CI, then merge it before creating an implementation branch. Include a short Markdown design/rationale in the same PR. Example approval record (placeholders are not real approvals):

```json
{
  "mock_path": "docs/mockups/<slug>/mock.png",
  "mock_sha256": "<sha256 of exact approved bytes>",
  "approved_by": "<actual owner>",
  "approved_at": "<ISO-8601 time>",
  "approval_reference": "<real chat message or GitHub approval reference>",
  "scope": "<approved visual and interaction states>"
}
```

Implementation PR must point to the unchanged record in current main (which must equal its merge base), and keep the approved artifact bytes unchanged. If UI changes beyond approved scope, stop and obtain a new mock approval. Cross-reviewer must independently verify approval evidence and compare actual UI to the mock (including driver safety); hash matching alone cannot establish permission. Direct UI paths conservatively require a mock. Other changes which affect visible behavior must also declare UI impact YES, even if they are outside UI source folders.

## PR fields and mechanical limits

- `Implementer: <unique session ID>`
- `Cross-review: PASS | <full current head SHA> | <distinct reviewer session ID> | <actual review report permalink or unique run ID, plus outcome>`
- `UI change: NO | <specific reason>` or `YES | <approved scope>`
- `Mock approval: N/A` for NO; for YES, approved record path from base.
- A relevant Markdown doc must be added or modified; deleting a doc is insufficient.
- Update the PR body after independent review of the final commit, which triggers CI; if head changes, old review fails.
- The gate checks format, distinct declared IDs, exact SHA, file changes and mock hash/base lineage. It cannot authenticate identities, verify actual approval or prove meaningful docs/review. Reviewers and merge coordinator must verify evidence rather than invent it. Do not weaken the gate mid-review; changing the gate itself requires independent review and owner authorization.
- Required branch protection should enforce the workflow status checks and prohibit bypass; configuration remains an owner/repository settings choice. No workflows run autonomous agents. The existing map API keys ([details](../address-vietmap.md#key-handling)) and the explicitly approved [main-only signing key](main-signed-build.md) are the limited CI credential exceptions; PR builds do not restore the shared signing key. The coordinator follows the branch gates.
