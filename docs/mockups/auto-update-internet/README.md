# APK downloads over validated Internet · owner review pending

![Day OFF and night ON, each 1600×720](settings.svg)

Two 1600×720 mdpi design frames for the existing Settings dialog. Version 464 is sample data. No new control, navigation, prompt, permission, HOME layout or installation action. Close remains 64dp high and the source/disable buttons 70dp. The owner should review both the data charge warning and the proposed treatment of existing ON users. Approval is pending. Keep the original Settings v1 and HOME v2 records immutable.

| Location | Vietnamese | English |
|---|---|---|
| Below source selection | Kiểm tra hằng ngày. Có thể mất phí dữ liệu di động. | Daily checks. Mobile data charges may apply. |
| Enabled, left card | Dùng cả mạng di động. Có thể mất phí dữ liệu. | Uses mobile data too. Data charges may apply. |
| Waiting, right card | Chờ Internet, đỗ xe và tài nguyên ổn định. | Waiting for Internet, park and stable resources. |

## Driver state and interruptions

| State | Proposed behavior |
|---|---|
| Fresh P, zero speed, no reverse | Existing explicit setup, OFF and verified HOME tap only. Android confirms installation. |
| Idling without confirmed P | Block setup, download and handoff. |
| Moving | Cancel optional work and hide the action. No popup or deferred tap. |
| Reverse | Yield immediately to OEM camera. No updater focus. |
| Stale, unknown or conflicting | Revoke eligibility even with settings open. Recheck on recovery. |

## Implementation plan after separate approval and merge

Base 863d88ca890abbb80de1a3c83aaa271d1e7604b1 (444 commits + 20 = 464).
Za002App starts UpdaterOwner. Its default-network callback and synchronous
UpdatePlatformEvidence checks reject cellular and metered hotspots today.
The shared gate affects diagnostics, daily discovery, SAF reads, READY and
handoff. Update only the updater's network predicate to require Android
INTERNET and VALIDATED on the current default network, independent of
transport or billing. Unknown or lost evidence blocks work. Keep the
independent diagnostic log upload policy unchanged.

There is no updater WorkManager request to replace. UpdateConsentStore
persists the daily stamp before metadata reads. Migrate the old schedule
once for eligible key-bound ON users, preserving OFF, guard, owned grant,
legacy probe-only scope, attempt high-water, READY and pending handoff.
Existing ON users may incur charges after upgrade. A 464 binary still needs
its original eligible network and trusted feed or a separately authorized
same-signer upgrade to a higher version. No working private feed or provider
cellular access is assumed.

Reuse the process IO owner, default callback and single shared lease.
On actual loss during discovery or transfer, cancel, wait for quiescence
and permit one durable recovery attempt per daily window after validated
reconnection and 60 s of stable resources. Coalesce flapping events.
SAF may lack seek support, so restart interrupted reads from zero within
the existing 128 MiB cap per attempt, 16 KiB buffer and cooperative 120 s
deadline. Never re-fetch a verified stage or retry an integrity rejection.
Keep park, memory, thermal, disk and essential-work vetoes, signed manifest,
monotonic version/sequence, hash, signer and final installer checks.
No new poll, timer, queue or automatic installation.

Before runtime edits, test Wi-Fi, cellular, metered hotspot, captive portal,
loss during metadata and APK reads, reconnect storms, OFF during recovery,
464 ledger migration and repeated restart, rejected candidates and READY
reuse. Run JVM, lint, debug/release builds and instrumentation compilation.
Compare 464 and candidate on a stationary bench for day/night readability,
interruption, HOME latency, PSS, thermal and 10+ hour reconnect soak.
File defects as GitHub issues. This proposal supplies no device evidence.
