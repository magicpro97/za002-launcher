# Main-only signed Android CI

The owner explicitly approved CI build/signing on main, not the runtime feature PRs,
publishing, or installation. The prior PR build only runs on pull-request events.
Keep those existing checks, including the evidence gate, without the shared debug
signing key. This separate workflow runs on canonical repository main pushes only,
checks out the event SHA without persisted Git credentials and confirms exact HEAD.
The reviewed main code and build tools are trusted on the ephemeral runner; this
is not permission to add an arbitrary signing branch or event.

The configured signing secret is scoped to the restore step, decoded silently to
a new mode-0600 debug keystore, and removed in cleanup. Missing or invalid inputs,
existing key, invalid checkout, unexpected APK multiplicity, failed API-29-minimum
signature verification, or wrong certificate are failures. Both PR and main use
the existing Android compile/lint/unit/simulator/profile task set. Main reports the
exact event commit, APK digest, size, package/version and verified signer; it does
not upload an APK, create a release or share a public Drive link. The workflow
does not change versionCode generation. A main build can have a lower versionCode
than the separately delivered probe APK 419, so CI success is not an installable
or distributable update. Any future delivery is separately authorized, private
and requires exact APK checks against the installed and previously delivered versions.

Scope: host-only CI tooling; no Android runtime, permission, dependency, vehicle
or driver-state behavior changes. One ephemeral job per main push, bounded to 45
minutes with no service/timer or resource burden on the vehicle. Unit tests use
synthetic command and key bytes only; no genuine credentials or APK are read by
the host fixtures. Prior to implementation the new test suite fails because the
guard/restore/verify entrypoint and main workflow do not yet exist. Run
`python3 -m unittest discover -s scripts -p 'test_*.py'` and the existing PR
Android CI; real main signer verification is post-merge operational evidence,
not a result that synthetic fixtures or PR build can establish.
