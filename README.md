# LocalMind Android

独立 Android APK，目标是在手机上**完全离线**运行本地大模型。不 Root、不修改系统分区、不需要解锁 Bootloader，只用普通应用权限。

## 当前状态（第一阶段：0.1.0）

已完成：

- 可独立构建、可安装的 APK（`app.localmind`，minSdk 26 / targetSdk 35）
- 原生 View 聊天界面骨架：标题、模型选择、对话区、输入框、发送
- 通过系统文件选择器（SAF）选择任意 `.gguf` 文件，并申请持久化读权限
- 自适应启动图标、浅色主题、edge-to-edge 安全区内边距适配（Android 15+）
- Gradle Wrapper（8.9）+ GitHub Actions 云端构建

**尚未完成（明确标注，不是已实现功能）：**

- ❌ llama.cpp 未集成，**没有任何本地推理能力**
- ❌ 选择模型后只能拿到文件 URI，不能加载权重、不能生成 token
- ❌ 没有 CoT（思维链）过滤逻辑——因为还没有推理输出可过滤
- ❌ 没有会话持久化、没有多轮上下文管理
- ✅ 已在真机（realme GT 7 Pro / Android 17）安装并成功启动，界面渲染正常（2026-12-08 验收）

界面与文案已经如实反映以上限制，不会伪造"模型已运行"的假象。

## 版本与产物

| 项 | 值 |
| --- | --- |
| 包名 | `app.localmind` |
| versionName | `0.1.0` |
| versionCode | `1` |
| minSdk / targetSdk / compileSdk | 26 / 35 / 35 |
| ABI | 通用（当前无 native 库） |
| 签名 | Android Debug（v2 方案） |

产物：`app/build/outputs/apk/debug/app-debug.apk`

## 构建

需要 JDK 17、Android SDK（build-tools 35.0.0、platform android-35）。

```bash
./gradlew assembleDebug
```

`local.properties` 里写 `sdk.dir=/path/to/android-sdk`。

### 在 ARM64 Linux 上构建（如手机上的 Ubuntu 容器）

Google 官方的 `aapt2` 与 `zipalign` 只有 x86_64 版本，在 ARM64 主机上会报
`cannot execute binary file`。解决办法是使用静态编译的 ARM64 版 build-tools，
通过 Gradle 属性覆盖 aapt2：

```bash
# 一次性准备（二选一：自己编译，或用社区预编译的静态 aarch64 包）
curl -LO https://github.com/lzhiyong/android-sdk-tools/releases/download/35.0.2/android-sdk-tools-static-aarch64.zip
unzip -q android-sdk-tools-static-aarch64.zip -d /opt/sdk-tools-arm64

# 写入 ~/.gradle/gradle.properties（不要提交到仓库，这是机器级配置）
android.aapt2FromMavenOverride=/opt/sdk-tools-arm64/build-tools/aapt2
```

之后 `./gradlew assembleDebug` 即可正常编译资源。CI（x86_64 runner）不需要这个覆盖。

## 技术基线

- Kotlin 2.0.21
- Android Gradle Plugin 8.7.3
- Gradle 8.9
- JDK 17
- 无第三方运行时依赖（仅平台 API + Kotlin 标准库）

## 路线图

1. **第一阶段（本次）**：基础 APK 可构建、可安装 —— **已完成，真机启动通过**
2. 第二阶段：接入 llama.cpp（NDK + JNI，arm64-v8a），加载 GGUF 并跑通一次生成
3. 第三阶段：流式输出 UI、CoT 隐藏（只显示最终回答）、多轮上下文、模型管理
4. 第四阶段：性能调优（线程数、KV cache 量化、可选 GPU/Vulkan 后端）
