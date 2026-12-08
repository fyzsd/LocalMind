#!/usr/bin/env bash
# 在 x86_64 CI runner 上构建 JNI 库：直接用官方 NDK 的 clang（CI 主机是 x86_64，能跑）。
# 本地 ARM64 开发机请用 scripts/build-native.sh（它走 NDK sysroot + 主机 clang）。
set -euo pipefail

: "${ANDROID_NDK_HOME:?请设置 ANDROID_NDK_HOME 指向 NDK 根目录}"
L=${LLAMA_CPP_DIR:-../llama.cpp}
API=${ANDROID_API:-26}
OUT=app/src/main/jniLibs/arm64-v8a
TOOLCHAIN=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64
SR=$TOOLCHAIN/sysroot

mkdir -p "$OUT"
[ -f "$L/build-android/src/libllama.a" ] || {
  echo "缺少 $L/build-android/src/libllama.a，请先用 NDK 工具链编译 llama.cpp"
  exit 1
}

"$TOOLCHAIN/bin/clang++" \
  --target=aarch64-linux-android${API} --sysroot="$SR" \
  -std=c++17 -O2 -fPIC -shared -static-libstdc++ \
  -Wl,-z,max-page-size=16384 -Wl,--gc-sections -Wl,-s \
  -ffile-prefix-map="$(pwd)=." -ffile-prefix-map="${L}=llama.cpp" \
  -I"$L/include" -I"$L/ggml/include" \
  app/src/main/cpp/llama_core.cpp app/src/main/cpp/llama_jni.cpp \
  -o "$OUT/liblocalmind_llama.so" \
  -Wl,--start-group \
    "$L"/build-android/src/libllama.a \
    "$L"/build-android/ggml/src/libggml.a \
    "$L"/build-android/ggml/src/libggml-base.a \
    "$L"/build-android/ggml/src/libggml-cpu.a \
  -Wl,--end-group \
  -llog -landroid -lm -ldl

echo "built: $OUT/liblocalmind_llama.so"
ls -lh "$OUT/liblocalmind_llama.so"
