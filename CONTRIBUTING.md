# Project rules

## Commits
- One feature = one commit. No chains of "fix", "fix the fix".
- A mistake in a feature is corrected inside its own commit: amend it, or `git commit --fixup` and autosquash if it is not the last one.
- Do not rewrite commits that are already pushed without the owner's approval.
- A commit builds and passes the tests. Its message says in English what the feature does.
- Commits are signed by the owner only: no co-authors, no mention of the tools used.
- Commit and push only when the owner asks.

## Code
- DRY, KISS, elegant. No over-engineering: no layer, option, abstraction or dependency that nothing needs today. Deleting beats adding.
- English only in code, comments, identifiers and scripts.
- Text shown to the user lives in `res/values` (English) and `res/values-it` (Italian), never in Java.
- Language rules and test words of a specific language live in data files (`dict/*.json`, `app/src/test/resources`).
- No word or phrase is ever special-cased to fix a prediction. Every correction and suggestion comes from counts and probabilities;
  a wrong one is fixed in the algorithm or in the data, for all words. Reported cases may appear in the test data only.
- Comment only the why that the code cannot show.

## Product
- No permissions, no network, no runtime dependencies. What is learned leaves the device only in a backup the user makes.
- Nothing is learned or suggested in password fields; nothing is learned in incognito.
- Closed keyboards: clean room, no code, resources or decompiled material. Open ones may lend pieces if their licence allows it in a GPL-3.0 project, with credit in the README.
- Typing must never wait: slow work stays off the main thread.

## Before a release
- `./gradlew testDebugUnitTest connectedDebugAndroidTest lintRelease assembleRelease` passes.
- `aapt2 dump permissions` on the APK lists no permission.
- A change to the engine is measured with `dict/Eval.java`, before and after.
- Raise `versionCode` for every APK handed out, `versionName` for every version: the file is called `FreeKey-versionName-versionCode.apk`.
