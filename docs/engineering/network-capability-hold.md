# Direct network controls: capability decision and HOLD

**Scope:** [owner-approved mock v4](../mockups/network-capability-v4/README.md) remains approved
for its exact design and interactions. This record explains why no direct network controls
are implemented or shipped in the current ordinary sideload launcher. It changes no APK,
permissions, runtime, UI, device settings, owner role or prior approval artifact.

## Evidence at source revision e517f3b6bda7c4562186dffd57547bd92677fedd

- **OBSERVED / SOURCE:** `app/build.gradle.kts:44-45` sets min SDK 29 and target SDK 31;
  line 109 describes the sideload target. Android 10 is the intended ZA002 OS.
- **OBSERVED / SOURCE:** `app/src/main/AndroidManifest.xml:19` declares
  `ACCESS_NETWORK_STATE`; it does not declare `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`,
  `MODIFY_PHONE_STATE` or `READ_PHONE_STATE`. Its existing `WRITE_SECURE_SETTINGS`
  declaration (line 45) concerns freeform window support and is not evidence of a grant
  or authorization to change global airplane state. A manifest declaration alone is not
  evidence of a runtime grant, system/owner status or carrier authorization.
- **OBSERVED / SOURCE:** `ui/HomeScreen.kt:891-892` renders passive signal/Wi-Fi glyphs.
  These are not toggle controls or proof of actual radio state; no new controls are shipped.
  `ui/HomeViewModel.kt:296` has a fake-signals parked branch, which must never authorize
  real network writes.
- **INFERRED:** no authorized usable write path is established by this source and available
  records. Current ZA002 firmware, package identity, actual grants, roles, hardware/SIM
  and supported state reads have **not** been observed. Do not state that the physical ROM
  definitively cannot support any control; hypothetical legitimately privileged installs
  differ from the current ordinary sideload.

## Capability matrix (official SDK references checked 2026-12-28)

| Control | Public SDK write/read conditions | Current conclusion |
|---|---|---|
| Wi-Fi | Android's [Wi-Fi manager](https://developer.android.com/reference/android/net/wifi/WifiManager#setWifiEnabled(boolean)) disallows ordinary target-29+ apps from enabling/disabling Wi-Fi through this API; documented exemptions are existing device owner, profile owner or system app. Relevant Wi-Fi permissions, hardware, policy and readable actual enabled state must also be established. A Wi-Fi connection/traffic observation is not the same as the switch's enabled state. | No qualifying role or grants established; no Wi-Fi direct control in this source. Do not seek a role, privilege, older target SDK or alternate bypass. |
| Mobile data (mock 4G glyph) | [TelephonyManager.setDataEnabled](https://developer.android.com/reference/android/telephony/TelephonyManager#setDataEnabled(boolean)) is available from API 26 and deprecated in 31; API 31+ has [setDataEnabledForReason](https://developer.android.com/reference/android/telephony/TelephonyManager#setDataEnabledForReason(int,%20boolean)) for the user's data preference. These require existing authorized `MODIFY_PHONE_STATE` or carrier privileges for the applicable user/subscription case. [isDataEnabled](https://developer.android.com/reference/android/telephony/TelephonyManager#isDataEnabled()) reports user preference, not connectivity availability. The telephony feature, relevant active/default-data subscription, permissions/privileges and readable state must be verified. | No actual privilege, relevant subscription or writable capability established. The glyph denotes user data enablement, not a selected radio technology or network-mode setting. |
| Airplane mode | [Settings.Global](https://developer.android.com/reference/android/provider/Settings.Global#AIRPLANE_MODE_ON) exposes the global state for reading; general apps are not authorized to modify global settings. No legitimate documented OEM writer for this specific installation is established. The presence or reading of a setting, or the unrelated manifest declaration above, does not establish a write API. | Hidden unless an authorized, officially documented OEM capability is evidenced separately. No fabricated writer, broadcast, hidden API, global-settings write or fallback navigation. |

The SDK references describe potential paths and their restrictions, not device-specific
measurement or proof that an installation satisfies the exemptions. No permission/role
acquisition, active toggles, retries, shell/root or private/vendor reverse-engineered interfaces
are within scope.

## Eventual stationary read-only capability verification checklist

Only if the owner separately authorizes a future stationary session:

1. Record firmware/Android API, installed APK revision/target SDK and relevant package
   identity (redacted as needed); do not alter the installation or vehicle controls.
2. Gather existing, read-only official platform or OEM evidence of hardware/features,
   existing permission grants and qualifying owner/system/carrier status (if any);
   distinguish declared permission from actual grant, ordinary HOME app from device/profile
   owner and carrier authorization from a particular subscription's presence. Do not request
   permissions/roles, install tooling or change device policy. Unobservable = unknown.
3. For each control, establish whether the official state-read API can report the actual
   enabled/disabled state; for mobile data also confirm an applicable data-capable subscription.
   A network connection, icon or speed is not proof of an enabled preference. If access
   is denied, unavailable or state is uncertain, mark that control unknown/hidden. Do not
   write or switch anything to test whether an API works.
4. Record the applicable official API and existing access basis, including any OEM documentation
   for airplane mode; if missing, leave HOLD. Separate source/SDK evidence from observed
   stationary device evidence and any inference. Do not claim a successful write based on
   a read, role alone or an emulator.
5. Only revisit implementation once an independently reviewable authorized capability path is
   known. Preserve approved fixed 64×64 dp slots, individual hiding, day/night states,
   fresh confirmed park/reverse gating at execution, locked appearance, no fabricated state
   and no automatic retries/polling. A fake parked input must never authorize actual writes.
   Normal sideload may legitimately show zero direct controls; existing passive indicators stay.

This is a checklist, not an executable procedure. No actual device/session contact, capability
read or write, test drive, deployment, permission change or physical measurements were performed.

## Review disposition

EBS-COR-01, EBS-UX-01/EBS-UX-02, EBS-RES-01: source/API review in the
[evidence-based review standard](evidence-based-review.md) supports a **HOLD on runtime
implementation**, not a claim of hardware failure. The approved mock and
[quality gate](quality-gate.md) remain unchanged. Had a genuine authorized capability
been established, implementation would still require test-first independent review, matched
UI/performance verification and applicable physical/10+ hour evidence; none is claimed.
This PR is documentation only and must not be interpreted as shipping the feature.
