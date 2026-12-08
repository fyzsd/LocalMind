// LocalMind 推理核心：不依赖 JNI，Android 与主机测试共用同一份实现。
#pragma once

#include <atomic>
#include <functional>
#include <string>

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

// 加载模型；失败返回 nullptr。
Session * load(const std::string & path, int n_ctx, int n_threads);

// 形如 "参数量 0.60B · 词表 151936 · 上下文 2048"
std::string info(Session * s);

void cancel(Session * s);

void release(Session * s);

// 同步生成。on_token 只会收到完整的 UTF-8 字符串（多字节字符不会被打断）。
// 返回 false 表示中途失败或被取消。
bool generate(Session * s, const std::string & user_text, int max_tokens, const TokenCb & on_token);

// 一个汉字可能被切成两个 token，这里只在凑齐完整字符后才回调。
size_t utf8_complete_prefix(const std::string & s);

}  // namespace lmcore
