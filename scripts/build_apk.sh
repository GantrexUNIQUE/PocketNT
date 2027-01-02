#!/usr/bin/env bash
# Builds the PocketNT Android app without Gradle: aapt2, javac, d8, apksigner.
# Packages build/android/pocketnt as lib/arm64-v8a/libpocketnt.so and pntgpu, which draws for it
# with Vulkan, as libpntgpu.so, and pntsound, which has Android's audio, as libpntsound.so,
# and pntsetup, which unpacks the Windows image, as libpntsetup.so. The Windows
# programs of our own, the shell, the graphics driver and the audio library, are
# assets: the app puts them into its root, so an update brings them along. They need zig.
# POCKETNT_APP_ID=com.pocketnt.app.test makes an app that can be installed beside the usual one.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
PLATFORM="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)"
ANDROID_JAR="$PLATFORM/android.jar"
if [[ -z "${JAVA_HOME:-}" && -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]]; then
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
fi
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"

OUT="$ROOT/build-apk"
KERNEL="$ROOT/build/android/pocketnt"
# POCKETNT_FAST=1 builds only the app: it reuses the kernel, shell and driver already in build/.
if [[ "${POCKETNT_FAST:-0}" = 1 ]]; then
  echo "[apk] fast build: kernel, shell and driver are not rebuilt" >&2
else
  "$ROOT/scripts/build_kernel.sh"
  if command -v zig >/dev/null; then
    "$ROOT/scripts/build_shell.sh"
    "$ROOT/scripts/build_driver.sh"
  else
    echo "[apk] zig is not installed: the shell and the graphics driver are left out unless they are built" >&2
  fi
fi

rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/classes" "$OUT/dex" "$OUT/apk/lib/arm64-v8a" "$OUT/apk/assets"

ID="${POCKETNT_APP_ID:-com.pocketnt.app}"
MANIFEST="${POCKETNT_MANIFEST:-$ROOT/app/AndroidManifest.xml}"
RES="$ROOT/app/res"
if [ "$ID" != "com.pocketnt.app" ]; then
  # A build beside the usual one says so in its name.
  cp -r "$ROOT/app/res" "$OUT/resrc"
  sed -E "s/(<string name=\"app_name\"[^>]*>)[^<]*/\1PocketNT dev/" "$RES/values/strings.xml" > "$OUT/resrc/values/strings.xml"  # -i differs on a Mac
  RES="$OUT/resrc"
fi
sed -E "s/com\.pocketnt\.app\.(files|documents)\"/$ID.\1\"/" "$MANIFEST" > "$OUT/AndroidManifest.xml"
"$BT/aapt2" compile --dir "$RES" -o "$OUT/res/compiled.zip"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$ANDROID_JAR" \
  --manifest "$OUT/AndroidManifest.xml" --rename-manifest-package "$ID" --java "$OUT/gen" \
  $([[ -n "${POCKETNT_RELEASE:-}" ]] || echo --debug-mode) \
  "$OUT/res/compiled.zip"

SRC=("$ROOT/app/src" "$OUT/gen")
"$JAVAC" --release 17 -nowarn -classpath "$ANDROID_JAR" -d "$OUT/classes" \
  $(find "${SRC[@]}" -name '*.java')
"$BT/d8" --release --min-api 26 --lib "$ANDROID_JAR" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')
[[ ! -f "$PLATFORM/data/api-versions.xml" ]] ||
  "$ROOT/scripts/check_api.py" "$BT/dexdump" "$PLATFORM/data/api-versions.xml" "$OUT/dex/classes.dex"

cp "$KERNEL" "$OUT/apk/lib/arm64-v8a/libpocketnt.so"
cp "$ROOT/build/android/pntgpu" "$OUT/apk/lib/arm64-v8a/libpntgpu.so"
cp "$ROOT/build/android/pntvk" "$OUT/apk/lib/arm64-v8a/libpntvk.so"
[[ -f "$ROOT/build/android/libpntbuf.so" ]] && cp "$ROOT/build/android/libpntbuf.so" "$OUT/apk/lib/arm64-v8a/libpntbuf.so"
cp "$ROOT/build/android/pntvideo" "$OUT/apk/lib/arm64-v8a/libpntvideo.so"
cp "$ROOT/build/android/pntsound" "$OUT/apk/lib/arm64-v8a/libpntsound.so"
cp "$ROOT/build/android/pntcamera" "$OUT/apk/lib/arm64-v8a/libpntcamera.so"
cp "$ROOT/build/android/pntsetup" "$OUT/apk/lib/arm64-v8a/libpntsetup.so"
for f in pntshell.exe pnt{d3d,audio,camera,mf,devenum,capture,sxs,ui,gl,vk,video}{,64,32}.dll; do
  [[ -f "$ROOT/build/guest/$f" ]] && cp "$ROOT/build/guest/$f" "$OUT/apk/assets/"
done
if ls "$OUT"/apk/assets/*.dll >/dev/null 2>&1; then "$ROOT/scripts/check_files.py" "$OUT"/apk/assets/*.{dll,exe}; fi
[[ -f "$ROOT/driver/vulkan/pntvk.json" ]] && cp "$ROOT/driver/vulkan/pntvk.json" "$OUT/apk/assets/"
# Without what only a debugger needs; the files in build/android keep it.
NDK="${ANDROID_NDK_HOME:-$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)}"
# The freedreno OpenGL library, the counters and the direct-present helper of this fork.
[[ -f "$ROOT/build/android/pntgl" ]] && cp "$ROOT/build/android/pntgl" "$OUT/apk/lib/arm64-v8a/libpntgl.so"
cp "$ROOT/build/android/libgpuclock.so" "$OUT/apk/lib/arm64-v8a/libgpuclock.so"
cp "$ROOT/build/android/libdirect.so" "$OUT/apk/lib/arm64-v8a/libdirect.so"
# Mesa's Gallium freedreno driver (OpenGL ES / EGL), when scripts/build_turnip.sh built it with FREEDRENO_GL=1.
for f in libEGL_freedreno.so libGLESv2_freedreno.so libgallium_dri.so libdrm.so; do
  [[ -f "$ROOT/build/turnip/gl/$f" ]] && cp "$ROOT/build/turnip/gl/$f" "$OUT/apk/lib/arm64-v8a/$f"
done
[[ -f "$ROOT/driver/freedreno-dri3/freedreno-dri3.zip" ]] && cp "$ROOT/driver/freedreno-dri3/freedreno-dri3.zip" "$OUT/apk/assets/freedreno-dri3.zip"
STRIP="$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip 2>/dev/null | head -1 || true)"
[[ -n "$STRIP" ]] && "$STRIP" --strip-debug "$OUT"/apk/lib/arm64-v8a/*.so
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X "$OUT/unsigned.apk" classes.dex)
(cd "$OUT/apk" && zip -q -X -r "$OUT/unsigned.apk" lib assets)

"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
KS="${POCKETNT_KEYSTORE:-$HOME/.android/debug.keystore}"
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:${POCKETNT_KS_PASS:-android}" \
  --out "$OUT/PocketNT.apk" "$OUT/aligned.apk"
echo "[apk] $OUT/PocketNT.apk"
