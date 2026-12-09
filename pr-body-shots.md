## Problem

The store listing needs screenshots per language (Play requires at least two phone screenshots). The physical test phone is shared with other inspection sessions and has been held by those sessions for a long time, so every attempt to capture on it stalls.

## Change

- `app/src/androidTest/java/com/example/StoreScreenshotTest.kt` — an instrumented test that sets the language and the onboarding flag in DataStore, launches `MainActivity`, walks the four bottom-bar tabs (tags `tab_explore`, `tab_saved`, `tab_vip`, `tab_add_worker`) and photographs the full screen with `UiAutomation.takeScreenshot()`. Runs for `ar`, `fr`, `en` → 15 PNGs.
- `.github/workflows/store-screenshots.yml` — manual-only workflow that boots an emulator, forces the body to 1080x1920 (Play rejects any screenshot with a side longer than 2:1; a stock Pixel 6 is 1:2.22), runs only that test, pulls the files with `run-as`, verifies each is a real image, and uploads them as an artifact.

## Why an emulator and not the phone

No other change is possible while the device is occupied, and the listing cannot ship without the shots. The CI emulator is throwaway, so it does not contend for the shared phone.

## Test evidence

The workflow run attached to this pull request (or the manual dispatch on `main` after merge) must be green and its artifact must contain 15 non-empty PNGs. The test asserts every written file exists and is larger than 20 KB, so a run that captures nothing cannot pass.
