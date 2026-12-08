# 第二阶段规划：llama.cpp + NDK/JNI

> 状态：**规划稿，尚未实施**。本文档只描述方案，代码库里目前没有任何 native 代码。

## 目标

在 LocalMind（`app.localmind`）内离线加载 `Qwen3-8B` GGUF 并完成一次真实推理，
流式输出到聊天界面，且**界面永不显示模型内部 CoT**。

## 硬约束

| 约束 | 说明 |
| --- | --- |
| 不 Root / 不改系统分区 | 全部走普通应用私有目录 + SAF 授权 |
| ABI | 只打 `arm64-v8a`，`abiFilters += "arm64-v8a"` |
| 页面大小 | Android 15+ 可能有 16KB 页；链接参数必须带 `-Wl,-z,max-page-size=16384` |
| 内存 | Qwen3-8B Q4_K_M ≈ 4.7 GiB 权重；16GB 机器可用，但要防被 LMK 杀（前台服务 + 合理 `-c`） |
| 离线 | 不引入任何联网推理；首次只允许用户自己挑模型文件 |

## 工具链：ARM64 主机上的 NDK 问题

官方 NDK 的 `toolchains/llvm/prebuilt/linux-x86_64/bin/clang` 是 **x86_64 二进制**，
在本机（aarch64）跑不起来，和第一阶段的 `aapt2` 是同一个坑。三种解法：

1. **本机方案（推荐验证）**：只取 NDK 的 `sysroot`，用主机 `clang-18 + ld.lld-18`
   以 `--target=aarch64-linux-android26` 交叉编译。宿主与目标同为 aarch64，
   不需要模拟，速度正常。
2. **CI 方案（最稳）**：GitHub Actions 的 x86_64 runner 直接用官方 NDK + CMake，
   产物作为 artifact。本机只负责验证逻辑。
3. 社区静态 aarch64 版 NDK 工具链（可用性不如前两者，备选）。

第一阶段的构建脚本应当对这两种环境都成立：`externalNativeBuild.cmake` 只在
`local.properties` 指定了 NDK 路径时启用，CI 上由 `android-ndk` action 注入。

## 目录结构（计划）

```
app/src/main/cpp/
├── CMakeLists.txt
├── llama_jni.cpp            # JNI 边界：只做参数校验 + 线程调度
├── common/log.h             # __android_log_print 封装
└── third_party/llama.cpp/   # git submodule，锁定 tag
```

`app/build.gradle.kts`：

```kotlin
defaultConfig {
    ndk { abiFilters += "arm64-v8a" }
    externalNativeBuild { cmake { arguments += listOf("-DGGML_OPENMP=OFF") } }
}
externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
```

关键编译选项（bionic 没有 libomp，必须关掉 OpenMP）：

- `-DGGML_OPENMP=OFF`
- `-DGGML_NATIVE=OFF`（不要按构建机 CPU 生成本机指令）
- `-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+i8mm`（骁龙 8 系 Oryon 核心支持）
- `-DGGML_LLAMAFILE=OFF`（可选，减少不必要依赖）
- `CMAKE_BUILD_TYPE=Release`，`-DANDROID_STL=c++_shared` 或静态 libc++

## JNI 接口（计划）

```kotlin
object LlamaBridge {
    external fun init(modelPath: String, nCtx: Int, nThreads: Int): Long   // 返回 native handle
    external fun generate(handle: Long, prompt: String, maxTokens: Int, sink: TokenSink)
    external fun cancel(handle: Long)
    external fun release(handle: Long)
}
```

- 生成跑在独立 native 线程，通过 `JNIEnv->CallVoidMethod` 回调 `onToken(String)`，
  避免阻塞 UI 线程；C→Java 调用前必须 `AttachCurrentThread`，结束后 `Detach`。
- 取消：置 `std::atomic<bool>`，在 token 循环里检查。

## 模型文件获取

`ACTION_OPEN_DOCUMENT` 拿到的 `content://` URI 不保证可 `mmap`：

1. 先 `ParcelFileDescriptor.openFileDescriptor`，若 `fstat` 是普通文件，可直接用
   `/proc/self/fd/<fd>` 交给 llama.cpp（零拷贝，最省时间）；
2. 若是 pipe 或压缩容器，退化为复制到 `filesDir/models/<sha256前16位>.gguf`，
   带进度条，复制完成后再加载。

## CoT 隐藏（核心要求 6）

Qwen3 的思考段被 `……` 包裹。**双保险**：

1. 请求侧：调用 `/no_think` 或模板参数 `enable_thinking=false`，从源头少生成思考；
2. 输出侧：在 Kotlin 层做增量状态机过滤，绝不把 `thinking` 段喂给 UI。

状态机要点（流式下最容易被忽略的地方是**跨 chunk 的前缀截断**）：

```
状态：NORMAL -> (遇到 "<thi") PENDING -> (凑齐 " thinking") THINKING -> (遇到 "") NORMAL
```

- `PENDING` 时保留最多 `" thinking".length - 1` 个字符的尾巴，等下一个 chunk 再判定；
- `THINKING` 中同样要对 `<｜end▁of▁thinking｜>` 做同样的尾巴缓冲；
- 思考内容可以写入独立的 `reasoningText` 缓冲（默认不渲染），
  后续做「展开推理过程」开关时直接用。

## 分步落地（每步都要能构建 + 验证）

| 步 | 内容 | 验证方式 |
| --- | --- | --- |
| 2a | 交叉编译链打通：写一个 `helloLM` JNI 函数返回字符串 | 装机调用，界面显示返回值；`readelf -d` 无异常依赖 |
| 2b | 编入 llama.cpp，`loadModel` 返回层数/参数量 | 用 Qwen3-8B 真机加载成功，日志打印 tensor 数 |
| 2c | 单轮生成 + 流式回调 | 真机生成 ≥20 token，速度记录 |
| 2d | CoT 过滤 + 取消 + 多轮上下文 | 提问「你好」界面不出现思考段 |
| 2e | 性能调优 | `-t 4/6/8`、KV q8_0、`-ngl` 试验对比 |

## 风险与对策

- **首次编译很慢**：llama.cpp 全量编译在手机上可能十几分钟，考虑 CI 出 `.so` 再拉回本地打包。
- **16KB 页**：忘记加 `max-page-size` 会导致 Android 15+ 安装/运行失败，必须在 2a 步就带上并验证。
- **内存被杀**：8B 模型 + KV cache 接近可用内存上限，需要前台服务并让用户可选 `-c 2048`。
- **ABI 单一**：只出 arm64-v8a，不提供 32 位，安装到 32 位设备会失败（目标机型不受影响）。
