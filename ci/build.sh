#!/usr/bin/env bash
# Builds the APK in CI. Run from the project root (the folder containing gradlew).
set -euo pipefail
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}"
echo "NDK: $ANDROID_NDK_HOME"

SHERPA_VERSION=1.13.8          # must match app/src/main/kotlin/com/k2fsa/sherpa/onnx/Tts.kt
WORK="${RUNNER_TEMP:-/tmp}/kokoro-work"
mkdir -p "$WORK"
ASSETS=app/src/main/assets
JNI=app/src/main/jniLibs/arm64-v8a
rm -rf app/src/main/jniLibs "$ASSETS"
mkdir -p "$JNI" "$ASSETS"

# ── 1. Voice model: download, shrink, test, package ──────────────────────────
python3 -m venv "$WORK/venv"
# shellcheck disable=SC1091
source "$WORK/venv/bin/activate"
pip install -q numpy onnx onnxruntime "sherpa-onnx==$SHERPA_VERSION"
python ci/prepare_model.py "$WORK" "$ASSETS"
cp "$WORK/model-report.txt" ./model-report.txt
deactivate

# ── 2. Native engine (sherpa-onnx + ONNX Runtime for Android) ────────────────
TAR="$WORK/sherpa-android.tar.bz2"
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v${SHERPA_VERSION}/sherpa-onnx-v${SHERPA_VERSION}-android.tar.bz2"
if curl -fL --retry 3 --retry-delay 5 -o "$TAR" "$URL"; then
  mkdir -p "$WORK/android-libs"
  tar xf "$TAR" -C "$WORK/android-libs"
  SRC="$(find "$WORK/android-libs" -type d -name arm64-v8a | head -1)"
  [ -n "$SRC" ] || { echo "ERROR: no arm64-v8a folder in the sherpa-onnx Android package"; find "$WORK/android-libs" | head -30; exit 1; }
  cp "$SRC"/*.so "$JNI"/
else
  echo "Prebuilt Android libraries not found at $URL; building from source (about 15 minutes)."
  git clone --depth 1 --branch "v${SHERPA_VERSION}" https://github.com/k2-fsa/sherpa-onnx "$WORK/sherpa-src"
  ( cd "$WORK/sherpa-src" && export ANDROID_NDK="$ANDROID_NDK_HOME" && bash build-android-arm64-v8a.sh )
  cp "$WORK/sherpa-src/build-android-arm64-v8a/install/lib/"*.so "$JNI"/
fi
ls -l "$JNI"

# ── 3. Verify the native libraries before spending time on Gradle ────────────
# (Output goes to variables: "grep -q" closing a pipe early would trip pipefail.)
NM="$(ls "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-nm | head -1)"
READELF="$(ls "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-readelf | head -1)"
JNI_SYMS="$("$NM" -D "$JNI/libsherpa-onnx-jni.so")"
JNI_DYN="$("$READELF" -d "$JNI/libsherpa-onnx-jni.so")"
case "$JNI_SYMS" in *"Java_com_k2fsa_sherpa_onnx_OfflineTts_newFromFile"*) echo "OK: JNI entry points present";;
  *) echo "ERROR: libsherpa-onnx-jni.so has no OfflineTts JNI entry points"; exit 1;; esac
case "$JNI_SYMS" in *"Java_com_k2fsa_sherpa_onnx_OfflineTts_generateWithConfigImpl"*) echo "OK: generateWithConfig present";;
  *) echo "ERROR: this sherpa-onnx build lacks generateWithConfig"; exit 1;; esac
echo "$JNI_DYN" | grep NEEDED || true
if [ ! -f "$JNI/libonnxruntime.so" ]; then echo "ERROR: libonnxruntime.so is missing"; exit 1; fi
case "$JNI_DYN" in *"libc++_shared.so"*)
  if [ ! -f "$JNI/libc++_shared.so" ]; then
    CXX="$(find "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" -path '*aarch64-linux-android/libc++_shared.so' | head -1)"
    echo "Adding libc++_shared.so from the NDK: $CXX"
    cp "$CXX" "$JNI"/
  fi;;
esac

chmod +x gradlew
./gradlew --no-daemon assembleDebug
ls -l app/build/outputs/apk/debug/
