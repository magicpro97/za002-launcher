# Android skill selection

Google's [google/skills](https://github.com/google/skills) links to the dedicated [android/skills](https://github.com/android/skills) collection. That collection is a better fit than GCP-specific agent, deployment or observability tooling for this local Android HOME app.

Six upstream skills are vendored unchanged, including references and license, pinned by source commit and SHA-256 in `android-skills.lock.json`:

- jetpack-compose-performance: stable state, recomposition, allocation, drawings and jank.
- anr-audit-and-fix: evidence-based main-thread blocking and ANR analysis.
- bitmap-memory-analyzer: bitmap/native/GPU retention and trim behavior.
- android-profiler: Perfetto CPU/memory/frame trace workflows.
- r8-analyzer: shrinker configuration and APK/dependency cost.
- testing-setup: tests and regression strategy; preserve existing infrastructure.

The parked-app and adaptive UI skills target other form factors/APIs or categories, so they are not installed; use official car quality principles as constrained by the local driver UX policy. The launcher doesn't need Google Cloud plugins, credentials or new app dependencies for these changes. The skills are tooling guidance only, never bundled in the APK.

To update, review the upstream diff and licenses first, update the selected directories and lock hashes deliberately, and rerun the integrity test. Do not auto-update or auto-execute upstream scripts. If tools are unavailable, record NOT RUN rather than falling back to fabricated evidence.
