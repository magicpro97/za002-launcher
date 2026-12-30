# Tailscale reconnect on Android 10 and later (API 29+)

For API 29 the passive callback removes the default NOT_VPN, TRUSTED and NOT_RESTRICTED filters individually. It never requests a network or requires INTERNET to observe a VPN transition.

Physical verification is tracked in [#43](https://github.com/magicpro97/za002-launcher/issues/43). First use defaults to On. A corrupt store recovers with auto off to avoid losing an opt-out. A failed read never authorizes a send.

The resumed session owns callback registration, including teardown on pause. Each refresh or tap has a 3 s cooperative timeout. Platform calls can outlast cancellation, so recheck job, session, wake, CAN and reverse generations before writing or sending. Updates coalesce to at most two refreshes per second, with no retry timer. A failed callback registration leaves status unavailable until the next resume. The platform snapshot uses allNetworks (deprecated from API 31) alongside callbacks so a manual tap does not trust cached evidence. The observed networks are limited to those visible to the launcher.

Plan and baseline a723fcb3, approved [settings row and state matrix](mockups/tailscale-v1/README.md) in #41. Reconnect an existing installation on HOME resume, network transitions or wake. No HOME geometry, login, disconnect, permission request, background service or queued user action.

| Evidence at execution | Result |
| --- | --- |
| Resumed HOME, fresh confirmed CAN P at zero, no reverse | Allow preference change. Connect only with all prerequisites. Manual works with auto off. Back dismisses. |
| Stopped outside P, conflicting or stale/missing CAN | Lock and discard unsent work. Fresh CAN alone never fires a request. |
| Moving or reverse | No controls or requests, preserve OEM priority. |
| API 29+, package visible (queries for API 30+), enabled exported receiver advertising CONNECT_VPN with existing access | Explicit IPNReceiver only. Missing, disabled, denied or ambiguous route disables connect. |
| One non-VPN network with INTERNET, NOT_VPN and VALIDATED, without CAPTIVE_PORTAL | Both paths require this. Validation after a portal is an internet transition. Reachability to Tailscale remains unproven. |
| Visible TRANSPORT_VPN | Report VPN, block connect and reset attempts. Provider identity remains unknown. |
| Up non-loopback 100.64/10 IPv4 | Ignore carrier NAT on interfaces mapped by LinkProperties to NOT_VPN networks. Unmapped hints or incomplete evidence leave VPN unknown and block both paths without confirming success. |

The coordinator ruled out AutomationActivity because [upstream](https://github.com/tailscale/tailscale-android/blob/a160125fdda6341ee68e7f37eda820282f31a538/android/src/main/java/com/tailscale/ipn/AutomationActivity.kt#L34-L50) can open setup/consent. Android provides no cross-app readiness check. [StartVPNWorker](https://github.com/tailscale/tailscale-android/blob/a160125fdda6341ee68e7f37eda820282f31a538/android/src/main/java/com/tailscale/ipn/StartVPNWorker.java) may post a high-importance notification when unprepared. Delivery, timing after ACC sleep, OS visibility and OEM behavior require physical verification. Only observed VPN state changes status.

One Hilt owner, one resumed observation session, one conflated callback stream and one serialized IO check. Drop competing taps. Cancel at pause, unregister in cleanup. Settle 1.5 s, coalesce network bursts, no polling. Count every unconfirmed automatic send, including exceptions, up to three per cycle with 60 s minimum spacing. Reset count on VPN up, internet restoration, wake, toggle or manual request. Shed auto work under reduced pressure and suspend optional checks under severe pressure. Recover on subsequent events. Log bounded reasons through AppLog without addresses.

Only an explicit Boolean AccStatus is accepted. False is ACC off. Missing or malformed values cannot signal a wake. Background wakes are discarded. Resume, wake, network callbacks and taps capture parked authorization and interruption generations before buffering or switching threads. A wake invalidates older work and only an eligible wake resets the cycle. The initial callback snapshot also respects resume authorization. Recovery alone cannot authorize earlier events. Each resumed session retains one latest wake marker. Interface names are local to a single IO snapshot, with at most one LinkProperties lookup per visible non-VPN network.

Round 2 at baseline `57e741ea` addresses two races within the approved matrix. A trigger could pair an old P sample with a new interruption count. Publish the park generation inside the immutable CAN sample, keep it through continuous fresh P, and invalidate old work across conflict, clear or a gap of 5 s or more. Compare the captured generation at the final authorization check after other gates, including for toggles and wake resets. No CAN writer waits for platform IPC. Once submitted, a broadcast cannot be recalled.

On API 29+ a LinkProperties-only change can add or remove the mapping between a cellular interface and a NOT_VPN network. Treat it as an invalidation with the same arrival guard, conflation, pressure limits and IO snapshot as capability changes. Never retain callback payloads or infer VPN identity from a mapped address. Test both directions with fixed capabilities and verify actual callback delivery and interface visibility on the stationary bench.

EBS-COR-01/ARCH-01/RES-01 host tests cover policy, prerequisites, transitions, failure and persistence. Compare matched profileable builds on stationary VF3/ZA002 against baseline for HOME startup, frames, CPU, PSS, FDs, thermal recovery, UX and 10+ hour soak per [quality gate](engineering/quality-gate.md). No extra persistent job or listener after pause, no unexplained crash/ANR or sustained growth, investigate repeated >10% regression. Physical release remains on hold.
