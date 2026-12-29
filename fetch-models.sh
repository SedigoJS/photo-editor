#!/bin/sh
# Downloads the three free models into the app. Pinned and checksummed.
set -eu
dir="$(dirname "$0")/app/src/main/assets/models"
mkdir -p "$dir"
get() { # name sha256 url
    if ! echo "$2  $dir/$1" | sha256sum -c --status 2>/dev/null; then
        curl -fL --retry 3 -o "$dir/$1" "$3"
        echo "$2  $dir/$1" | sha256sum -c
    fi
}
hf=https://huggingface.co
get lama.onnx 4512adab295ee5a5e02ccd1bdf8d45dccbac88309d9cff1532ffd5de876f02a4 \
    $hf/mayocream/lama-manga-onnx/resolve/b55497aadbfcb9740e1ed16f008268d71b4f3f79/lama-manga.onnx
get ctd.onnx 1a86ace74961413cbd650002e7bb4dcec4980ffa21b2f19b86933372071d718f \
    $hf/mayocream/comic-text-detector-onnx/resolve/a5d67ec772adef819ef5b0e7aa701fcf4c8bf74a/comic-text-detector.onnx
get upscale.onnx 50a74fafe6b348f8aa538eba75852afe81b445a97aefe3b4d7062532b72e7bfa \
    $hf/deepghs/waifu2x_onnx/resolve/333b95cc88a6a9f39abb6426ab580f0d673f1185/20230329/onnx_models/swin_unet/art/scale2x.onnx
