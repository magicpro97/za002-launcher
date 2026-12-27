# Storage entry quota admission

## Review finding and plan

`StorageQuota.prune` previously decremented the retained-entry count after successful deletions but only checked bytes when returning `allowed`. If a cache contains more entries than `maxEntries` and deletions fail, a low byte total still allowed a new address cache file. This breaks the documented 1,000-file cap on a full or problematic filesystem.

Scope: deny admission if either retained count or reserved byte budget cannot be met. This is a fail-closed resource admission check, not a new deletion policy. Preserve protected/active media, chronological pruning, existing quotas and fallback behavior. No changes to camera, vehicle signals, UI design, settings or operator actions.

## Implementation and evidence

- Require `count <= maxEntries` as well as the existing byte condition.
- Added JVM regression cases for unsuccessful deletion below the byte cap and successful pruning at the count boundary, written before the source change. Local SDK is unavailable; test-first red and full Android verification are not yet observed.
- `AddressCache.put` already checks `allowed` before writing to disk; it can retain the bounded RAM cache even when disk admission fails. Housekeeping continues its existing cleanup. Existing bug-snapshot code can separately inspect its pre-existing behavior; do not broaden this fix.
- Runtime gates remain HOLD until actual CI, matched performance and UX checks, and applicable stationary physical ZA002 10+ hour soak evidence are available.

No release or driving-test authorization is implied.
