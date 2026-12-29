# Panel (manga cleaner)

Android app that removes lettering from manga pages and redraws the art behind it. Everything runs on the phone.

## Use

1. **Open** a page.
2. Swipe over the lettering with one finger (two fingers zoom and move).
   - **Smart** picks out the letters under the swipe.
   - **Outline** is for hollow sound effects with thick black outlines.
   - **Plain** marks exactly what you swipe. **Erase** removes marks.
3. **Redraw marked areas**. Swipe leftovers and redraw again. **Undo** and redo step back and forth. **Hold to compare** shows the original.
4. **Export** as PNG, original size or 2x upscaled, into `Pictures/Panel`.

Only marked pixels change.

## Build

Needs JDK 17+, Gradle 8.14 and the Android SDK.

    ./fetch-models.sh        # about 320 MB
    gradle assembleDebug

GitHub Actions builds the APK on each push. With the `SIGNING_KEY` repository secret (the keystore, base64) it also publishes
[the latest `panel.apk`](https://github.com/SedigoJS/photo-editor/releases/latest), which installs over the previous one.

## Models

| File | Source | License stated by the source |
|---|---|---|
| lama.onnx | mayocream/lama-manga-onnx | Apache-2.0 |
| ctd.onnx | mayocream/comic-text-detector-onnx | Apache-2.0 (the original dmMaze/comic-text-detector project is GPL-3.0) |
| upscale.onnx | deepghs/waifu2x_onnx (waifu2x by nagadomi, MIT) | none stated |

Check these before giving the app to anyone else.
