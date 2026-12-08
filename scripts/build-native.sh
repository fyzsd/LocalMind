#!/usr/bin/env bash
# 在 ARM64 主机上构建 LocalMind 的 llama.cpp JNI 库（不依赖 NDK 的 x86_64 clang）。
# 前置：llama.cpp 已用 tools/android-arm64.cmake 交叉编译出静态库（见 README）。
set -euo pipefail

SR=${ANDROID_NDK_SYSROOT:?请先 export ANDROID_NDK_SYSROOT=.../ndk/toolchains/llvm/prebuilt/<host>/sysroot}
L=${LLAMA_CPP_DIR:-../llama.cpp}
API=${ANDROID_API:-26}
OUT=app/src/main/jniLibs/arm64-v8a

mkdir -p "$OUT"
[ -f "$L/build-android/src/libllama.a" ] || { echo "缺少 $L/build-android/src/libllama.a，请先交叉编译 llama.cpp"; exit 1; }

${CXX:-clang++-18} \
  --target=aarch64-linux-android${API} \
  --sysroot="$SR" -rtlib=compiler-rt -fuse-ld=${LD_LLD:-lld-18} \
  -std=c++17 -O2 -fPIC -shared -static-libstdc++ \
  -Wl,-z,max-page-size=16384 -Wl,--gc-sections -Wl,-s \
  -ffile-prefix-map="$(pwd)=." -ffile-prefix-map="${L}=llama.cpp" \
  -I"$L/include" -I"$L/ggml/include" \
  app/src/main/cpp/llama_core.cpp \
  app/src/main/cpp/llama_jni.cpp \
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
readelf -d "$OUT/liblocalmind_llama.so" | grep NEEDED
