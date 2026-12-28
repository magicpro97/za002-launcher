# Offline replay harness: fresh evidence contract

Baseline `927d0b5`: the host wrapper ignored instrumentation failure and pulled a fixed device
report name. Missing input frames return without writing a report, so a completed previous run
could be misrepresented as current evidence. The replay test also closed its writer before
appending the required terminal summary.

The fix is limited to test/tooling, not production code, detector behavior, camera/control
logic, UI, app resources or navigation. Use the host wrapper only with an authorized stationary
test device or emulator and a known, matching frame dataset. The caller owns that input
directory; supplying `--frames` pushes frames using the existing convention, not a clean/reset
of the directory. Do not treat replay metrics as physical-device or driver-safety verification.

- Each wrapper invocation generates a unique report filename in its own temporary host
  staging directory, passes that filename to the replay test, and selects only that test
  method. The test validates the test-owned basename and refuses to overwrite a preexisting
  run-specific file. The manual fixed report remains supported but is not used by the wrapper.
- Require successful ADB instrumentation and a one-test JUnit success result. Pull only
  the run-specific report. Missing input or transport/test failure means no fresh valid result.
- The test writes frame rows and terminal summary inside a single writer lifetime, closing on
  success or exception. Each decoded bitmap is recycled even on exception. Unreadable input
  fails the run rather than silently corrupting frame denominators. JSON uses escaped
  filenames and locale-independent numeric formatting.
- Host validation streams frame rows, requires a nonempty dataset with one terminal summary
  and matching frame count, and rejects malformed or partial JSONL. Only after validation
  does the wrapper atomically replace `adas-harness-results.jsonl` from the staging directory.
  On failure a prior local report remains unchanged and must not be treated as current.
  Staging and the run-specific remote report are removed on exit (remote cleanup best-effort,
  e.g. a disconnected device may retain a test report); no background worker or retry is added.
  Validation is schema/structural integrity, not verification of the numerical claims.

Host regression command (fake ADB, temporary fixtures, never a real device):
`PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s scripts -p 'test_*.py'`.
Before the fix, the new regression suite failed 9 subcases, including stale report replay
after failure/no input, partial/empty reports and overwriting prior evidence on invalid JSON.
After the fix the full host suite passed. The PR's Android CI must compile the instrumentation
test and build/test affected modules; no on-device replay, performance, driver UX or physical
soak evidence is claimed for this test-only change.
