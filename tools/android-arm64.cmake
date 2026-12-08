# ARM64 主机上交叉编译到 Android（arm64-v8a），不依赖 NDK 的 x86_64 clang。
# 用法：cmake -DCMAKE_TOOLCHAIN_FILE=/root/workspace/android-arm64.cmake ...
set(CMAKE_SYSTEM_NAME Linux)
set(CMAKE_SYSTEM_PROCESSOR aarch64)
set(CMAKE_TRY_COMPILE_TARGET_TYPE STATIC_LIBRARY)

# 用法：cmake -DCMAKE_TOOLCHAIN_FILE=tools/android-arm64.cmake \
#            -DANDROID_NDK_SYSROOT=/path/to/ndk/toolchains/llvm/prebuilt/<host>/sysroot
# 需要主机自带 clang / lld（本文件默认用 clang-18 / ld.lld-18，可按需改）。
set(ANDROID_NDK_SYSROOT "$ENV{ANDROID_NDK_SYSROOT}" CACHE PATH "NDK sysroot 绝对路径")
set(ANDROID_API 26)
set(ANDROID_TRIPLE "aarch64-linux-android${ANDROID_API}")

set(CMAKE_C_COMPILER "clang-18")
set(CMAKE_CXX_COMPILER "clang++-18")
set(CMAKE_AR "llvm-ar-18")
set(CMAKE_RANLIB "llvm-ranlib-18")
set(CMAKE_STRIP "llvm-strip-18")
set(CMAKE_LINKER "ld.lld-18")

set(CMAKE_SYSROOT "${ANDROID_NDK_SYSROOT}")

set(CMAKE_C_FLAGS_INIT "--target=${ANDROID_TRIPLE} -rtlib=compiler-rt -ffile-prefix-map=${CMAKE_SOURCE_DIR}=.")
set(CMAKE_CXX_FLAGS_INIT "--target=${ANDROID_TRIPLE} -rtlib=compiler-rt -ffile-prefix-map=${CMAKE_SOURCE_DIR}=.")
set(CMAKE_EXE_LINKER_FLAGS_INIT "-fuse-ld=lld-18 -Wl,-z,max-page-size=16384")
set(CMAKE_SHARED_LINKER_FLAGS_INIT "-fuse-ld=lld-18 -Wl,-z,max-page-size=16384")

set(CMAKE_FIND_ROOT_PATH "${ANDROID_NDK_SYSROOT}")
set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM NEVER)
set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE ONLY)
set(CMAKE_FIND_ROOT_PATH_MODE_PACKAGE ONLY)
