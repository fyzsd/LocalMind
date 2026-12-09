# LocalMind 项目当前状态（0.7.8）

> 更新时间：2026-12-09 · 分支 `main` · tag `v0.7.8`
> 定位：Android 本地大模型客户端，Kotlin + JNI + llama.cpp，离线优先，可选在线接口。

## 一、当前能力

- 本地 GGUF 推理：流式输出、CoT 过滤、token 滑动窗口、多轮上下文
- 模型库：Qwen3 0.6B / 1.7B / 4B / 8B 内置下载，显示大小、量化等级、内存提示
- 本地模型目录：SAF 授权一次，自动扫描 `.gguf`，点选加载
- 思考过程（CoT）：设置里开关，灰色小字折叠展示，只识别 `<think>`
- 设置页：深色模式（跟随系统/浅色/深色）、CoT、生成参数、系统 Prompt、在线接口（Key 掩码+眼睛）、引擎日志开关
- 关于页：版本、Slogan、llama.cpp & JNI、MIT、GitHub 入口、免责声明
- 空会话欢迎词：淡入/淡出，点输入框或发首条消息后隐藏，清空对话后恢复
- 流式抖动修复：瞬移吸底、用户上滑不强制拉回、payload 局部刷新、50ms 批量更新
- 线程数 `0` = 按 CPU 核心自动选择（设置页可改）
- 构建：本地 `scripts/build-native*.sh` 手写 clang++ 链接；CI 重新编 llama.cpp

## 二、已知问题

1. **CoT 标签**：只识别 `<think>`，不识别 `<thought>`。
2. **模型目录**：只扫第一层，不递归；卸载重装/换机需重新授权 SAF。
3. **参数生效**：`n_ctx` / `threads` 改完必须重新加载模型；UI 已提示但没有自动重载。
4. **英文未做**：没有 `values-en`，设置里语言项暂未展示（按计划下一轮补）。
5. **签名**：仍是 debug 签名；没有固定 release keystore，换机器/CI 构建的包不能互相覆盖安装。
6. **8B 负载**：纯 CPU，加载几十秒、占用约 5GB，长上下文可能 OOM；无 GPU 加速。
7. **安全**：API Key 以明文存在 `localmind.json`；日志可能包含路径/请求信息，外发前要脱敏。
8. **生成中清空对话**：旧逻辑存在索引失效风险，尚未专门处理，尽量避免生成途中清空。
9. **测试覆盖**：20 个单测（ChatHistory / LlamaConfig / ThinkFilter），设置页、关于页、目录扫描没有自动化测试。
10. **UI 收尾**：输入框焦点描边、圆形发送按钮、菜单弹窗圆角/缩放动画还没做。

## 三、下一步计划

### P0 · Vulkan GPU（已评估，未开工）
- 现状：`app/src/main/cpp` **没有 CMakeLists.txt**，JNI 由链接脚本直接编；Vulkan 开关在 llama.cpp 侧（`GGML_VULKAN=ON`）。
- 依赖：`glslc`、`spirv-headers`、Vulkan-Headers（NDK 只有 `vulkan.h`，没有 `vulkan.hpp`）。
- 已有：本机 `glslc` 2023.8、host gcc、CMake 3.28、NDK r27c；缺 `libvulkan-dev` / `spirv-headers`。
- 关键风险：静态链接会 DT_NEEDED `libvulkan.so`，无 Vulkan loader 的设备连 CPU 都起不来；且显存不足可能 native abort，JVM 接不住。
- 两条路线待定：**A** 独立 `libggml-vulkan.so`，探测通过再 dlopen（安全，工作量大）；**B** 静态链入，默认关、探测到再传 `n_gpu_layers=99`（快，有极小设备风险）。
- 下一步：先做“只编译不启用”验证，`n_gpu_layers` 仍传 0；再决定 A/B。

### P1
- RAG：文档导入 → 分块 → 本地/在线 embedding → SQLite 向量检索 → 回答带引用
- 英文资源与语言切换、固定 release keystore、设置页自动重载模型
- `<thought>` 支持、模型目录递归扫描

### P2
- 输入区/顶栏视觉收尾、弹窗动画、更多 UI 自动化测试
- 后台下载、断点续传、模型校验（SHA）

## 四、构建与发布

```bash
# 本地（ARM64 主机）
export ANDROID_NDK_SYSROOT=/opt/android-ndk/android-ndk-r27c/toolchains/llvm/prebuilt/linux-x86_64/sysroot
export LLAMA_CPP_DIR=/root/workspace/llama.cpp
./scripts/build-native.sh
./gradlew assembleDebug
```

- 版本约定：功能版 `0.7.8`、`0.8.0`；小修补 `0.7.71`、`0.7.72`（tag 同版本号）
- 发布：本地 `assembleDebug` → GitHub Release 上传 APK，设为 Latest
- APK 只含 `arm64-v8a`，模型文件与 API key 不进包
- CI：`.github/workflows/build-apk.yml`，push 到 `main` 自动跑测试 + 上传 artifact

## 五、关键文件

- `MainActivity.kt`：对话、菜单、流式生成、模型加载
- `SettingsActivity.kt` / `AboutActivity.kt`：设置与关于
- `ModelDirectory.kt` / `LocalModelAdapter.kt`：SAF 目录扫描与列表
- `ChatAdapter.kt` / `Message.kt`：气泡、CoT 折叠、payload 流式刷新
- `ThinkFilter.kt`：CoT 流式过滤
- `LlamaConfig.kt`：配置读写；`app/src/main/assets/models.json`：内置模型
- `app/src/main/cpp/llama_jni.cpp` / `llama_core.cpp`：JNI 与推理核心
- `scripts/build-native*.sh`：JNI 编译链接
