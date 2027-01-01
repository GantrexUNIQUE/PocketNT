#!/usr/bin/env bash
# Builds Mesa Turnip, the open-source Vulkan driver for Qualcomm Adreno GPUs, as a directly
# loadable Vulkan ICD for Android arm64. build_apk.sh packages the result as
# lib/arm64-v8a/libvk_turnip.so, and pntgpu/pntvk use it in place of the phone's vendor driver
# when the probe finds that it works (driver/common/vk_loader.cpp).
#
# Why: the vendor Vulkan driver of older Adreno phones (for example the Adreno 618) is often
# Vulkan 1.1 only and lacks extensions that PocketNT needs. Turnip reaches Vulkan 1.4 on the
# same GPU, without root: it talks to the kernel's KGSL driver, as the vendor driver does.
#
# Needs: the Android NDK (ANDROID_NDK_HOME), git, meson, ninja, python3 with mako, pyyaml and
# packaging, flex, bison, glslangValidator and pkg-config. The build takes 15 to 25 minutes.
#
#   scripts/build_turnip.sh
#
# Variables: MESA_COMMIT (default below), ANDROID_API (30), MESA_SRC (an existing Mesa tree),
# ANDROID_NDK_HOME.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [[ -z "$NDK" ]]; then
  NDK="$(ls -d "$HOME"/Library/Android/sdk/ndk/* "$HOME"/Android/Sdk/ndk/* 2>/dev/null | sort -V | tail -1 || true)"
fi
[[ -d "$NDK" ]] || { echo "Set ANDROID_NDK_HOME to an Android NDK" >&2; exit 1; }

API="${ANDROID_API:-30}"
# Mesa 26.3.0-devel, the tree the two patches in driver/turnip/patches were made against.
MESA_COMMIT="${MESA_COMMIT:-35b085c4c067f198ce0b6437d94678e47b9c645f}"
MESA_REPO="${MESA_REPO:-https://gitlab.freedesktop.org/mesa/mesa.git}"
WORK="$ROOT/build/turnip"
SRC="${MESA_SRC:-$WORK/mesa}"
BUILD="$WORK/build"
OUT="$WORK/libvulkan_freedreno.so"

for tool in git meson ninja python3 flex bison glslangValidator pkg-config; do
  command -v "$tool" >/dev/null || { echo "Missing $tool (see docs.mesa3d.org/android.html)" >&2; exit 1; }
done
if ! python3 -c 'import mako, yaml, packaging' 2>/dev/null; then
  echo "Installing Mesa's Python modules in $WORK/venv" >&2
  python3 -m venv "$WORK/venv"
  "$WORK/venv/bin/pip" install -q --upgrade pip meson mako pyyaml packaging
  export PATH="$WORK/venv/bin:$PATH"
fi

HOST="$(uname -s)"
case "$HOST" in
  Linux) NDK_HOST=linux-x86_64 ;;
  Darwin) NDK_HOST=darwin-x86_64 ;;
  *) echo "Unsupported host: $HOST" >&2; exit 1 ;;
esac
LLVM="$NDK/toolchains/llvm/prebuilt/$NDK_HOST"
CLANG="$LLVM/bin/aarch64-linux-android$API-clang"
[[ -x "$CLANG" ]] || { echo "No $CLANG: use an NDK with API $API" >&2; exit 1; }

# The pinned Mesa tree, with the two changes that make the driver loadable by an app.
if [[ ! -d "$SRC/.git" ]]; then
  mkdir -p "$SRC"
  git -C "$SRC" init -q
  git -C "$SRC" remote add origin "$MESA_REPO"
fi
if ! git -C "$SRC" cat-file -e "$MESA_COMMIT^{commit}" 2>/dev/null; then
  echo "[turnip] fetching Mesa $MESA_COMMIT"
  git -C "$SRC" fetch -q --depth=1 origin "$MESA_COMMIT"
fi
git -C "$SRC" checkout -q --force "$MESA_COMMIT"
git -C "$SRC" clean -q -fdx
for patch in "$ROOT"/driver/turnip/patches/*.patch; do
  echo "[turnip] applying $(basename "$patch")"
  git -C "$SRC" apply "$patch"
done

CROSS="$WORK/android-aarch64.txt"
mkdir -p "$WORK"
cat > "$CROSS" <<EOF
[binaries]
c = ['$CLANG']
cpp = ['$LLVM/bin/aarch64-linux-android$API-clang++']
c_ld = 'lld'
cpp_ld = 'lld'
ar = '$LLVM/bin/llvm-ar'
strip = '$LLVM/bin/llvm-strip'
ranlib = '$LLVM/bin/llvm-ranlib'
pkg-config = 'pkg-config'

[built-in options]
c_args = ['-O2', '-fno-semantic-interposition']
cpp_args = ['-O2', '-fno-semantic-interposition', '-Wno-c++11-narrowing']
c_link_args = ['-Wl,-z,max-page-size=16384', '-Wl,--build-id=none']
cpp_link_args = ['-Wl,-z,max-page-size=16384', '-Wl,--build-id=none', '-static-libstdc++']

[properties]
pkg_config_libdir = '/nonexistent'

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8'
endian = 'little'
EOF

rm -rf "$BUILD"
meson setup "$BUILD" "$SRC" --cross-file "$CROSS" --prefix=/usr --libdir=lib \
  --wrap-mode=default --force-fallback-for=expat --buildtype=release -Db_ndebug=true -Db_lto=false \
  -Dplatforms=android -Dplatform-sdk-version="$API" -Dandroid-stub=true -Dandroid-libbacktrace=disabled \
  -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Dgallium-drivers= \
  -Dopengl=false -Degl=disabled -Dgles1=disabled -Dgles2=disabled -Dglx=disabled -Dgbm=disabled \
  -Dllvm=disabled -Dvalgrind=disabled -Dlibunwind=disabled -Dlmsensors=disabled \
  -Dspirv-tools=disabled -Dzstd=disabled -Dexpat=enabled -Dvulkan-layers= -Dtools= -Dbuild-tests=false
ninja -C "$BUILD"
DESTDIR="$BUILD/install" meson install -C "$BUILD" --no-rebuild

built="$(find "$BUILD/install" -name libvulkan_freedreno.so | head -1)"
[[ -n "$built" ]] || { echo "libvulkan_freedreno.so was not produced" >&2; exit 1; }
"$LLVM/bin/llvm-strip" --strip-all -o "$OUT" "$built"
echo "[turnip] $OUT"
echo "[turnip] NEEDED: $("$LLVM/bin/llvm-readelf" -d "$OUT" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p' | tr '\n' ' ')"
echo "[turnip] build_apk.sh packages it as lib/arm64-v8a/libvk_turnip.so"

# FREEDRENO_GL=1 also builds Mesa's Gallium freedreno driver: the OpenGL ES 3.x / EGL part of freedreno, for
# pntgl on Adreno GPUs whose own OpenGL ES driver is too old. The results go to build/turnip/gl/ as
# libEGL_freedreno.so and libGLESv2_freedreno.so; pntgl does not load them yet (next step for OpenGL 3+).
if [[ "${FREEDRENO_GL:-0}" == "1" ]]; then
  GL_BUILD="$WORK/gl-build"
  rm -rf "$GL_BUILD"
  meson setup "$GL_BUILD" "$SRC" --cross-file "$CROSS" --prefix=/usr --libdir=lib \
    --wrap-mode=default --force-fallback-for=expat,libdrm -Dallow-fallback-for=libdrm \
    --buildtype=release -Db_ndebug=true -Db_lto=false \
    -Dplatforms=android -Dplatform-sdk-version="$API" -Dandroid-stub=true -Dandroid-libbacktrace=disabled \
    -Dvulkan-drivers= -Dgallium-drivers=freedreno -Dfreedreno-kmds=kgsl \
    -Dopengl=true -Degl=enabled -Dgles1=disabled -Dgles2=enabled \
    -Dglx=disabled -Dgbm=disabled -Dllvm=disabled -Dvalgrind=disabled -Dlibunwind=disabled -Dlmsensors=disabled \
    -Dspirv-tools=disabled -Dzstd=disabled -Dexpat=enabled -Dvulkan-layers= -Dtools= -Dbuild-tests=false
  ninja -C "$GL_BUILD"
  DESTDIR="$GL_BUILD/install" meson install -C "$GL_BUILD" --no-rebuild
  GL_OUT="$WORK/gl"
  mkdir -p "$GL_OUT"
  egl="$(find "$GL_BUILD/install" -name 'libEGL*.so' | head -1)"
  gles="$(find "$GL_BUILD/install" -name 'libGLESv2*.so' | head -1)"
  [[ -n "$egl" && -n "$gles" ]] || { echo "freedreno GL libraries were not produced" >&2; exit 1; }
  "$LLVM/bin/llvm-strip" --strip-all -o "$GL_OUT/libEGL_freedreno.so" "$egl"
  "$LLVM/bin/llvm-strip" --strip-all -o "$GL_OUT/libGLESv2_freedreno.so" "$gles"
  # What those two ask for at run time: Mesa's Gallium core and libdrm (a build for the kgsl kernel driver).
  for f in libgallium_dri.so libdrm.so; do
    src="$(find "$GL_BUILD/install" -name "$f" | head -1)"
    [[ -n "$src" ]] || { echo "$f was not produced" >&2; exit 1; }
    "$LLVM/bin/llvm-strip" --strip-all -o "$GL_OUT/$f" "$src"
  done
  echo "[freedreno] $GL_OUT/libEGL_freedreno.so, libGLESv2_freedreno.so, libgallium_dri.so, libdrm.so"
fi
