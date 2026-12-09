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
- **CoT 可开关**：默认隐藏模型的思考过程（think 段）；菜单勾选「显示思考过程」后，回答上方用灰色小字折叠展示推理内容，可点标题展开/收起
- **流式输出**：逐字显示，结束时给出 token 数与 tok/s
- **可选在线**：预设 DeepSeek / OpenAI / Kimi / 硅基流动，只填 key 就能用；`online.presets` 可自己增删
- **系统预设可编辑**：菜单里直接改 Prompt，留空恢复默认
- **生成参数可调**：`n_ctx` / `max_tokens` / `threads` / `top_k` / `top_p` / `temperature` 都能在 App 内改
- **来源可辨**：每条回复标注「模型 · 在线/本地」，切换模式会写进对话
- **附件**：可附加文本类文件作为上下文（txt/md/json/csv/log/代码）
- **多轮上下文**：按真实 token 做滑动窗口，系统预设与最近 3 轮常驻，超出预算从最旧整轮丢弃
- **模型库**：内置 Qwen3 0.6B/1.7B/4B/8B 下载链接，应用内一键下载并加载；每个模型名下方标注内存需求（4G/6G/8G/16G）以及体积与下载状态；下载前对线路做 1MB 测速，主站慢时自动切镜像
- **本地模型目录**：菜单里指定一个目录（默认指向 `Download/LocalMind`），自动扫描其中的 `.gguf` 并列出，点一下直接加载；每项显示文件大小与 `Q4_K_M` / `Q8_0` 等量化标签
- **模型零拷贝**：优先用 SAF 的 fd 直接 mmap，读不了才复制到私有目录
- **真机日志**：应用内可查看 llama.cpp 输出，方便排查

## 下载

到 [Releases](https://github.com/fyzsd/LocalMind/releases) 下载最新 APK。

- 当前版本 **0.7.8**：设置页 / 关于页、深色模式、空会话欢迎词、流式抖动修复
- 包名 `app.localmind`，minSdk 26（Android 8.0+），仅 `arm64-v8a`
- **debug 签名**，仅供自用/测试；商用请自行配置正式签名
- APK 不含模型文件，也不含任何 API key

## 使用

1. 安装后打开
2. 右上菜单 →「选择 GGUF 模型文件」，选本地的 Qwen3 系列模型（如 `Qwen3-8B-Q4_K_M.gguf`）
3. 等顶栏副标题显示出「参数量 · 词表 · 上下文」即可对话
   - 也可以走菜单 →「模型库（内置下载）」直接下载预设模型
   - 想把模型集中管理：把 GGUF 放进 `Download/LocalMind`，菜单 →「模型存储目录」授权该文件夹，之后打开就能看到目录里的 `.gguf`（带大小和量化标签），点一下直接加载
4. 想看模型的推理过程：菜单 → 勾选「显示思考过程」，回答上方会出现灰色折叠块
5. 要加附件：点输入框左侧 `+`
6. 要切换在线模型：菜单 →「在线接口设置」选预设（默认 DeepSeek），填上 key 保存即可；再用菜单里的「切换在线模型」上线
7. 要改系统预设或采样参数：菜单 →「系统预设（Prompt）」/「生成参数（上下文 / 采样）」，保存即写入 `localmind.json`

## 已实现 / 未实现

| 能力 | 状态 |
| --- | --- |
| llama.cpp 交叉编译为 arm64-v8a 静态库并链接进 JNI | ✅ |
| JNI 桥（加载 / 生成 / 取消 / 释放） | ✅ |
| GGUF 加载（mmap SAF fd，失败退化为复制） | ✅ |
| 流式输出 + CoT 可开关（灰色折叠展示，ThinkFilter 6 例） | ✅ |
| UTF-8 边界缓冲（汉字被切成两个 token 不乱码） | ✅ |
| Material 3 界面：气泡列表、顶栏菜单、附件、键盘避让 | ✅ |
| 可选在线通道（OpenAI 兼容，SSE 流式） | ✅ 协议已实测 |
| GPU（Vulkan / QNN） | ❌ 未接入，纯 CPU |
| 多轮上下文 | ✅ token 滑动窗口：系统预设 + 最近 3 轮常驻 |
| 系统预设 / 生成参数 | ✅ 菜单内可编辑，写回 `localmind.json` |
| 在线接口预设 | ✅ 内置 4 家，可在 `online.presets` 增删 |
| 回复来源标注 | ✅ 在线 / 本地一目了然 |
| 模型库（内置链接 + 应用内下载） | ✅ 测速选源、失败切镜像 |
| 本地模型目录 | ✅ SAF 授权一次，自动扫描 `.gguf`，显示大小与量化标签，点击加载 |
| 设置 / 关于页 | ✅ 深色模式、Prompt、生成参数、在线接口、日志开关、版本与开源声明 |

## 已知限制

- **纯 CPU 推理**：`n_gpu_layers = 0`，速度取决于机型；8B Q4_K_M 在旗舰手机上大致几 tok/s
- **每次生成重建 KV cache**：模型常驻，但 context 每轮重建，代价约几十毫秒
- **只支持 arm64-v8a**：32 位设备装不上
- 大模型（8B 级别）加载需要数十秒并占用 5GB 左右内存；模型库里的内存提示按经验值标注，实际占用随上下文长度增加
- 模型目录只扫描第一层，不递归子文件夹；权限基于 SAF，卸载重装或换机后需要重新授权
- CoT 目前只识别 `<think>` 标签；部分模型使用 `<thought>`，暂不会折叠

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

App 内：菜单 →「在线接口设置」。默认预设 **DeepSeek**，只填 API Key 也能用；
也可以切换 OpenAI / Kimi / 硅基流动 / 自定义。

规则：

- `base_url` 是 OpenAI 兼容根地址。App 会自动补 `https://`、去掉末尾斜杠，再拼 `/chat/completions`
- `model` 必须是**服务端真实存在的模型 id**，不是显示名，也不是服务商品牌名
- `api_key` 可选；只填 key 时地址和模型会回落到 DeepSeek 默认值
- 保存后写回 `/sdcard/Android/data/app.localmind/files/localmind.json`

预设存在 `online.presets` 数组里，可以自己增删（`name` 是给你看的，`model` 才是发给服务端的）：

```json
"online": {
  "enabled": true,
  "preset": "deepseek",
  "base_url": "https://api.deepseek.com/v1",
  "model": "deepseek-chat",
  "api_key": "",
  "presets": [
    { "id": "deepseek", "name": "DeepSeek", "base_url": "https://api.deepseek.com/v1", "model": "deepseek-chat" },
    { "id": "openai",   "name": "OpenAI",   "base_url": "https://api.openai.com/v1",   "model": "gpt-4o-mini" }
  ]
}
```

> 不要把真实 key 提交进仓库：APK 可反编译，写死的 key 等于公开。

### 为什么提示「该接口不支持这个模型名」（HTTP 400）

典型报错：

```
HTTP 400: {"error":{"message":"The supported API model names are deepseek-flash,
deepseek-v4-pro, but you passed blue fatfish.","type":"invalid_request_error"}}
```

- 请求**已经到达服务端、鉴权也通过了**，失败原因是 `model` 字段查不到
- `blue fatfish` 这类名字是预设的显示名或服务商品牌名，不是模型 id；服务端只认它注册过的 id
- 修法：把 `model` 改成报错里列出的名字（如 `deepseek-flash`），或换成服务商文档里的 id
- 该接口支持哪些模型：`GET {base_url}/models` 一般能列出来（需要带 `Authorization: Bearer <key>`）
- 对照：`401` 是 key 不对，连接失败是网络/地址问题，`400` 基本都是请求参数（多为 `model`）不对

小提示：0.7.2 起每条回复上方会标出「模型 · 在线/本地」，切换在线与离线时会写进对话，
不会再出现「以为在离线、其实是上一条在线回复」的混淆。

### 可调项

- **系统预设（Prompt）**：菜单内直接编辑，留空恢复默认；下一轮对话生效，历史保留
- **生成参数**：`n_ctx`、`max_tokens`、`threads`、`top_k`、`top_p`、`temperature`
  - 非法输入会回落当前值；`n_ctx` 自动按 256 对齐
  - `n_ctx` / `threads` 在模型加载时生效，改完需重新加载模型；采样参数下一轮生效

单元测试共 20 例（ChatHistory 8 / LlamaConfig 6 / ThinkFilter 6），`./gradlew testDebugUnitTest` 全过。

## 技术栈

- Kotlin 2.0.21 / AGP 8.7.3 / Gradle 8.9 / JDK 17 / Material 3
- llama.cpp（`ggml-org/llama.cpp`，见 CI 里锁定的 commit）
- 无第三方网络库（`HttpURLConnection` + 手写 SSE 解析）

## License

MIT，见 [LICENSE](LICENSE)。

第三方组件：llama.cpp 及其 ggml 后端为 MIT License（Copyright (c) 2023-2024 The ggml authors），
本项目以静态库方式链接，发布时请一并遵守其许可。
