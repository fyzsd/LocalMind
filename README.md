💡 关于代码的碎碎念
本项目由一名非科班的医学生发起。底层 Kotlin/C++/JNI 逻辑绝大部分由 AI Agent（如 DeepSeek Harness, ChatGPT）辅助生成，作者主要负责架构设计、需求提出、Debug 与真机体验测试。
代码可能并不完美，甚至有些粗糙，但它在真机上跑通了！欢迎各位真·大佬轻喷、提 Issue 或 PR 指导。

⚠️ 声明
本项目为个人折腾的产物。代码大量使用 AI 辅助生成，可能存在不规范或未完全优化的地方。请不要以商业级代码的标准来严格要求它（毕竟作者只是个医学生😂）。能跑就行，有问题欢迎提 Issue，但不接受无理谩骂。

# LocalMind Android

独立 Android APK，在手机上**完全离线**运行本地大模型。不 Root、不修改系统分区、不联网推理，只用普通应用权限。

## 当前版本 0.6.0：离线推理 + 可选在线通道 + 重做界面

相比 0.1.0（只有 UI 骨架），这一版把推理引擎真正编译并打包进去了：

| 能力 | 状态 |
| --- | --- |
| llama.cpp 交叉编译为 arm64-v8a 静态库并链接进 JNI | ✅ 已编译、已链接 |
| `System.loadLibrary` + JNI 桥（加载 / 生成 / 取消 / 释放） | ✅ 已实现 |
| GGUF 模型加载（优先 mmap SAF 的 fd，失败退化为复制） | ✅ 已实现 |
| 流式输出到界面 | ✅ 已实现 |
| **CoT 隐藏**：`think` 标签内容只进独立缓冲区，绝不进 UI | ✅ 已实现 + 6 个单元测试 |
| UTF-8 边界缓冲（汉字被切成两个 token 也不会乱码） | ✅ 已实现 |
| 单测 / lint | ✅ 6/6 通过，lint 0 问题 |
| **主机实测推理**（同一份 `llama_core` 代码 + 真实 GGUF） | ✅ 已跑通，见下方「验证记录」 |
| **真机跑通推理** | ⚠️ **待验证**（APK 已构建，需要装机实测） |

### 必须说清楚的限制

- **没有在真机上验证过推理能跑通**。原生代码逻辑只经过编译期检查，运行期行为（模型加载、token 生成）尚未实测。第一次跑不起来是有可能的，需要看 logcat。
- **每次生成重建 context**：模型常驻内存，但 KV cache 每次生成重建（为了绕开不同版本 KV 清理 API 的差异）。代价是每轮多几十毫秒。
- **单轮对话**：没有多轮上下文积累，每次提问独立。
- **纯 CPU 推理**：没有接 Vulkan/OpenCL GPU 后端，`n_gpu_layers = 0`。
- **只支持 arm64-v8a**：32 位设备装不上（目标机型不受影响）。

## 验证记录（2026-12-08）

1. **单元测试**：`ThinkFilterTest` 6/6 通过 —— 覆盖整块思考、逐字符切碎的标签、只剩思考、
   结尾半个标签、以及"思考内容绝不进入可见输出"。
2. **lint**：`No issues found`。
3. **主机推理实测**：把推理逻辑抽成 `llama_core`（不含 JNI），用 `tools/host_smoke.cpp`
   在主机上加载真实的 `Qwen3-0.6B-Q4_0.gguf` 跑完了完整流程 ——
   套 chat template、tokenize、decode、采样、UTF-8 边界缓冲全部正常，
   模型输出里确实包含 think 段，证明 CoT 过滤确有必要。
   日志：`build-*/host-smoke.log`。

**仍未验证**：这些代码在 Android/bionic 上的运行期表现。JNI 包装层、`System.loadLibrary`、
SAF 的 fd 直传路径只能真机验证。

## 界面

主流聊天 App 形态（Material 3）：

- **顶栏**：应用名 + 状态副标题（当前模型 / 在线模型名），右侧菜单：选择模型、切换在线、在线接口设置、引擎日志、清空对话
- **消息气泡**：用户靠右（品牌色）、助手靠左（白底描边）、系统提示居中（灰底胶囊）；支持长按选择文本
- **输入栏**：左侧 `+` 附件入口、中间多行输入框、右侧发送/停止 FAB
- **附件**：可选任意文本类文件（txt/md/json/csv/log/代码），内容会作为上下文随提问发送，上限 4000 字符
- 流式回答带光标提示，结束后插入一条「生成 N 个 token · X tok/s」状态

## 在线接口（可选）

App 默认纯离线。想用云端模型时有两种方式，**密钥都不会进仓库**：

1. App 内「在线接口设置（Key）」直接填 base_url / model / key，保存到
   `/sdcard/Android/data/app.localmind/files/localmind.json`
2. 直接编辑上面这个 json 的 `online` 段

```json
"online": {
  "enabled": false,
  "base_url": "https://api.deepseek.com/v1",
  "model": "deepseek-chat",
  "api_key": "",
  "timeout_ms": 60000
}
```

> 仓库里的 `assets/localmind.json` 只放空值和默认推理参数。
> **不要把自己的 key 提交进来**——APK 是可反编译的，写死的 key 等于公开。

## 版本与产物

| 项 | 值 |
| --- | --- |
| 包名 | `app.localmind` |
| versionName / versionCode | `0.6.0` / `16` |
| minSdk / targetSdk / compileSdk | 26 / 35 / 35 |
| ABI | `arm64-v8a`（含 `liblocalmind_llama.so`，8.1 MB） |
| 签名 | Android Debug（v2 方案） |

## 构建

### 1. 编译 llama.cpp 静态库（只需一次）

```bash
git clone --depth 1 https://github.com/ggml-org/llama.cpp
cd llama.cpp
cmake -S . -B build-android -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE=/path/to/android-arm64.cmake \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
  -DGGML_OPENMP=OFF -DGGML_NATIVE=OFF -DGGML_LLAMAFILE=OFF \
  -DGGML_CPU_ARM_ARCH="armv8.2-a+dotprod+i8mm" \
  -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF \
  -DLLAMA_BUILD_SERVER=OFF -DLLAMA_CURL=OFF -DBUILD_SHARED_LIBS=OFF
cmake --build build-android -j3 --target llama ggml
```

`android-arm64.cmake` 是关键：官方 NDK 的 clang 只有 x86_64 版本，在 ARM64 主机上跑不了，
所以直接借用 NDK 的 **sysroot**，用主机自带的 `clang-18 + ld.lld-18` 交叉编译。

> ⚠️ `CMAKE_POSITION_INDEPENDENT_CODE=ON` 不能省。默认编出来的静态库没有 `-fPIC`，
> 链接进 `.so` 时会报 `relocation R_AARCH64_ADR_PREL_PG_HI21 ... recompile with -fPIC`。

### 2. 编译 JNI 库

```bash
./scripts/build-native.sh          # 产物：app/src/main/jniLibs/arm64-v8a/liblocalmind_llama.so
```

### 3. 打包 APK

```bash
./gradlew assembleDebug
```

`local.properties` 里写 `sdk.dir=/path/to/android-sdk`。
在 ARM64 主机上还需要（写进 `~/.gradle/gradle.properties`，**不要提交**）：

```properties
android.aapt2FromMavenOverride=/path/to/arm64-build-tools/aapt2
```

## 技术基线

- Kotlin 2.0.21 / AGP 8.7.3 / Gradle 8.9 / JDK 17
- llama.cpp：`ggml-org/llama.cpp` @ `4e79b86`（2026-12-08）
- 无第三方运行时依赖（只有平台 API + Kotlin 标准库 + junit 测试依赖）

## 路线图

1. ~~基础 APK 可构建、可安装~~ ✅ 0.1.0
2. ~~接入 llama.cpp 并跑通一次生成~~ 代码完成，**真机验证待做**
3. 多轮上下文、模型管理、CoT 折叠查看
4. 性能调优：`-t` 扫描、KV cache q8_0、可选 GPU 后端

## License

MIT License，见 [LICENSE](LICENSE)。

第三方组件：llama.cpp 及其 ggml 后端为 MIT License（Copyright (c) 2023-2024 The ggml authors）。
本项目以静态库方式链接它，发布时请一并遵守其许可。
