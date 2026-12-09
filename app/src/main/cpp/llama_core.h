// LocalMind 推理核心：不依赖 JNI，Android 与主机测试共用同一份实现。
#pragma once

#include <atomic>
#include <functional>
#include <string>
#include <vector>

#include "llama.h"

namespace lmcore {

struct Session {
    llama_model * model = nullptr;
    const llama_vocab * vocab = nullptr;
    int n_ctx = 2048;
    int n_threads = 4;
    std::atomic<bool> busy{false};
    std::atomic<bool> cancel{false};
};

using TokenCb = std::function<void(const std::string &)>;

// 一轮对话消息（role: system / user / assistant）
struct ChatTurn {
    std::string role;
    std::string content;
};

// 采样与生成长度参数，由 Java 侧的配置决定，避免把参数硬编码在 native 里。
struct GenParams {
    int max_tokens = 512;
    int top_k = 40;
    float top_p = 0.95f;
    float temperature = 0.7f;
};

// 加载模型；失败返回 nullptr。
Session * load(const std::string & path, int n_ctx, int n_threads);

// 形如 "参数量 0.60B · 词表 151936 · 上下文 2048"
std::string info(Session * s);

void cancel(Session * s);

void release(Session * s);

// 同步生成。on_token 只会收到完整的 UTF-8 字符串（多字节字符不会被打断）。
// 返回 false 表示中途失败或被取消。
bool generate(Session * s, const std::vector<ChatTurn> & history, const GenParams & params,
              const TokenCb & on_token);

// 用当前模型的分词器数 token（失败返回 -1）
int32_t count_tokens(Session * s, const std::string & text);

// 把 llama.cpp / ggml 的日志重定向到内存环形缓冲，便于在 app 内查看与反馈。
void install_logger();

// 最近若干行日志（native 侧产生的，不含 Java 层）。
std::string dump_log();

void clear_log();

// 一个汉字可能被切成两个 token，这里只在凑齐完整字符后才回调。
size_t utf8_complete_prefix(const std::string & s);

}  // namespace lmcore
