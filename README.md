💡 关于代码的碎碎念
本项目由一名非科班的医学生发起。底层 Kotlin/C++/JNI 逻辑绝大部分由 AI Agent（如 DeepSeek Harness, ChatGPT）辅助生成，作者主要负责架构设计、需求提出、Debug 与真机体验测试。
代码可能并不完美，甚至有些粗糙，但它在真机上跑通了！欢迎各位真·大佬轻喷、提 Issue 或 PR 指导。

⚠️ 声明
本项目为个人折腾的产物。代码大量使用 AI 辅助生成，可能存在不规范或未完全优化的地方。请不要以商业级代码的标准来严格要求它（毕竟作者只是个医学生😂）。能跑就行，有问题欢迎提 Issue，但不接受无理谩骂。

# LocalMind Android

在手机上**本地运行大模型**的 Android 客户端。推理引擎是 llama.cpp（NDK + JNI 编译进 APK），
默认完全离线；需要时也可以把请求转到任意 OpenAI 兼容接口。

不 Root、不修改系统分区、不申请存储权限。

## 特性

- **离线优先**：GGUF 模型直接在本机推理，断网可用
- **CoT 隐藏**：模型的思考过程（think 段）只进独立缓冲区，界面只显示最终回答
- **流式输出**：逐字显示，结束时给出 token 数与 tok/s
- **可选在线**：填一个 `base_url + model + key` 即可切到云端模型，随时切回本地
- **附件**：可附加文本类文件作为上下文（txt/md/json/csv/log/代码）
- **多轮上下文**：保留对话历史，超出上下文预算时自动丢弃最旧的轮次
- **模型库**：内置 Qwen3 0.6B/1.7B/4B/8B 下载链接，应用内一键下载并加载；下载前对线路做 1MB 测速，主站慢时自动切镜像
- **模型零拷贝**：优先用 SAF 的 fd 直接 mmap，读不了才复制到私有目录
- **真机日志**：应用内可查看 llama.cpp 输出，方便排查

## 下载

到 [Releases](https://github.com/fyzsd/LocalMind/releases) 下载最新 APK。

- 包名 `app.localmind`，minSdk 26（Android 8.0+），仅 `arm64-v8a`
- **debug 签名**，仅供自用/测试；商用请自行配置正式签名
- APK 不含模型文件，也不含任何 API key

## 使用

1. 安装后打开
2. 右上菜单 →「选择 GGUF 模型文件」，选本地的 Qwen3 系列模型（如 `Qwen3-8B-Q4_K_M.gguf`）
3. 等顶栏副标题变成「模型已就绪」即可对话
   - 也可以走菜单 →「模型库（内置下载）」直接下载预设模型
4. 要加附件：点输入框左侧 `+`
5. 要切换在线模型：菜单 →「在线接口设置（Key）」填 `base_url / model / key`，再点菜单里的「切换在线模型」

## 已实现 / 未实现

| 能力 | 状态 |
| --- | --- |
| llama.cpp 交叉编译为 arm64-v8a 静态库并链接进 JNI | ✅ |
| JNI 桥（加载 / 生成 / 取消 / 释放） | ✅ |
| GGUF 加载（mmap SAF fd，失败退化为复制） | ✅ |
| 流式输出 + CoT 过滤（6 个单元测试） | ✅ |
| UTF-8 边界缓冲（汉字被切成两个 token 不乱码） | ✅ |
| Material 3 界面：气泡列表、顶栏菜单、附件、键盘避让 | ✅ |
| 可选在线通道（OpenAI 兼容，SSE 流式） | ✅ 协议已实测 |
| GPU（Vulkan / QNN） | ❌ 未接入，纯 CPU |
| 多轮上下文 | ✅ 保留历史，按上下文预算裁剪 |
| 模型库（内置链接 + 应用内下载） | ✅ 测速选源、失败切镜像 |

## 已知限制

- **纯 CPU 推理**：`n_gpu_layers = 0`，速度取决于机型；8B Q4_K_M 在旗舰手机上大致几 tok/s
- **每次生成重建 KV cache**：模型常驻，但 context 每轮重建，代价约几十毫秒
- **只支持 arm64-v8a**：32 位设备装不上
- 大模型（8B 级别）加载需要数十秒并占用 5GB 左右内存

## 构建

需要 JDK 17、Android SDK（build-tools 35、platform 35）。

### 1. 编译 llama.cpp 静态库

```bash
git clone --depth 1 https://github.com/ggml-org/llama.cpp
cd llama.cpp
cmake -S . -B build-android -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE=/path/to/LocalMind/tools/android-arm64.cmake \
  -DANDROID_NDK_SYSROOT=/path/to/ndk/toolchains/llvm/prebuilt/<host>/sysroot \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
  -DGGML_OPENMP=OFF -DGGML_NATIVE=OFF -DGGML_LLAMAFILE=OFF \
  -DGGML_CPU_ARM_ARCH="armv8.2-a+dotprod+i8mm" \
  -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF \
  -DLLAMA_BUILD_SERVER=OFF -DLLAMA_CURL=OFF -DBUILD_SHARED_LIBS=OFF
cmake --build build-android -j$(nproc) --target llama ggml
```

> `CMAKE_POSITION_INDEPENDENT_CODE=ON` 不能省，否则链接共享库时报 `relocation ... recompile with -fPIC`。
> 在 ARM64 开发机上构建时，官方 NDK 的 clang 是 x86_64 二进制跑不了，所以用 `tools/android-arm64.cmake`
> 借 NDK sysroot + 本机 clang；CI（x86_64）走 `scripts/build-native-ndk.sh`。

### 2. 编译 JNI 库

```bash
export ANDROID_NDK_SYSROOT=/path/to/sysroot
export LLAMA_CPP_DIR=/path/to/llama.cpp
./scripts/build-native.sh          # ARM64 开发机
# 或 ./scripts/build-native-ndk.sh # x86_64 主机 / CI
```

### 3. 打包

```bash
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew assembleDebug
```

在 ARM64 主机上还需要在 `~/.gradle/gradle.properties` 里指一个可执行的 aapt2（Google 官方只发 x86_64）：

```properties
android.aapt2FromMavenOverride=/path/to/arm64-build-tools/aapt2
```

## 在线接口配置

配置文件（首次启动自动生成，也可在 App 内改）：

```
/sdcard/Android/data/app.localmind/files/localmind.json
```

```json
"online": {
  "enabled": false,
  "base_url": "https://api.deepseek.com/v1",
  "model": "deepseek-chat",
  "api_key": "",
  "timeout_ms": 60000
}
```

> 不要把真实 key 提交进仓库：APK 可反编译，写死的 key 等于公开。

## 技术栈

- Kotlin 2.0.21 / AGP 8.7.3 / Gradle 8.9 / JDK 17 / Material 3
- llama.cpp（`ggml-org/llama.cpp`，见 CI 里锁定的 commit）
- 无第三方网络库（`HttpURLConnection` + 手写 SSE 解析）

## License

MIT，见 [LICENSE](LICENSE)。

第三方组件：llama.cpp 及其 ggml 后端为 MIT License（Copyright (c) 2023-2024 The ggml authors），
本项目以静态库方式链接，发布时请一并遵守其许可。
