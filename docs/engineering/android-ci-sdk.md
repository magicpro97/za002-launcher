# Android CI SDK bootstrap fix

PR #5 preliminary run [52152284863](https://github.com/magicpro97/za002-launcher/actions/runs/52152284863) failed in `android-actions/setup-android@v3` while sdkmanager tried to install the obsolete `tools` package. Compilation did not run. The [v3 action definition](https://github.com/android-actions/setup-android/blob/v3/action.yml) defaults to `tools platform-tools`; the [upstream documentation](https://github.com/android-actions/setup-android#the-deprecated-tools-package) confirms Google no longer serves `tools`.

Keep the existing action version and explicitly select `platform-tools`; the action already provides the command-line tools including sdkmanager. SDK 37 installation and all existing Android validation tasks remain mandatory. No app source, dependency, min/target SDK, driver interaction, or runtime budget is changed.

The evidence gate now requires Unit and Build verification on changes to its Android workflow itself, even when no app source changes. A regression checks workflow-path classification. Preliminary Android CI runs while evidence is HOLD, then the PR evidence is updated only using actual successful job results. Missing SDK/build/test evidence remains HOLD. No release or physical vehicle operation is authorized.
