# Panel (manga cleaner)

Android app (Kotlin, no AndroidX) for cleaning and redrawing manga pages for scanlation. The owner uses it on their own phone.

## Requirements from the owner
- Free, on-device. The owner marks lettering with a brush; only that area is redrawn.
- Priority: sound effects and redraw quality.
- Never lower picture quality: change only marked pixels, save PNG, keep the resolution.
- 2x upscale that keeps screentones.

## Layout
- `app/src/main/java/app/mangacleaner/Engine.kt`: models, mask snapping, tiling. No Android imports.
- `PageView.kt` painting and zoom. `MainActivity.kt` UI, load, undo/redo, export.
- UI follows the owner's "panel." phone design with an amber-on-charcoal palette (their design was mint).
- `fetch-models.sh`: pinned, checksummed models (not committed).

## Commands
- `./fetch-models.sh`
- `gradle testDebugUnitTest assembleDebug`
- Set `SAMPLE_PAGE=/path/page.pgm` to also run the real models in the tests.

## Releases
- Every pushed build is published as release `build-N` (N = 100 + run number), signed with the `SIGNING_KEY` secret. The owner updates from it.
- Never change the signing key: installed copies could no longer update.

## Rules
- The app requests no permissions. ONNX Runtime ships telemetry on by default: keep the removals in the manifest, and check again after upgrading it.
- The repository is public: never commit manga pages or signing keys.
