#include "llama_core.h"

#include <algorithm>
#include <cstdio>
#include <ctime>
#include <deque>
#include <mutex>
#include <vector>

namespace lmcore {
namespace {

std::mutex g_log_mutex;
std::deque<std::string> g_log_lines;
constexpr size_t kMaxLogLines = 400;

void log_callback(ggml_log_level level, const char * text, void * /*user_data*/) {
    if (!text) return;
    const char * tag = "[i]";
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: tag = "[E]"; break;
        case GGML_LOG_LEVEL_WARN:  tag = "[W]"; break;
        case GGML_LOG_LEVEL_DEBUG: tag = "[d]"; break;
        default: break;
    }
    std::lock_guard<std::mutex> lock(g_log_mutex);
    std::string buf(text);
    size_t start = 0;
    while (start <= buf.size()) {
        size_t nl = buf.find('\n', start);
        if (nl == std::string::npos) nl = buf.size();
        std::string line = buf.substr(start, nl - start);
        if (!line.empty()) {
            if (line.size() > 500) line.resize(500);
            g_log_lines.emplace_back(std::string(tag) + " " + line);
            while (g_log_lines.size() > kMaxLogLines) g_log_lines.pop_front();
        }
        if (nl == buf.size()) break;
        start = nl + 1;
    }
}


// 提交一批 token。用最朴素的 llama_batch 结构体，避免依赖新旧 batch 助手 API。
int32_t decode_chunk(llama_context * ctx, const std::vector<llama_token> & toks, int n_past,
                     bool want_logits) {
    const int n = static_cast<int>(toks.size());
    if (n <= 0) return 0;

    std::vector<llama_pos> pos(n);
    std::vector<int32_t> n_seq(n, 1);
    std::vector<llama_seq_id> seq_ids(n, 0);
    std::vector<llama_seq_id *> seq_ptrs(n);
    std::vector<int8_t> logits(n, 0);

    for (int i = 0; i < n; i++) {
        pos[i] = n_past + i;
        seq_ptrs[i] = &seq_ids[i];
    }
    if (want_logits) logits[n - 1] = 1;

    llama_batch batch = {};
    batch.n_tokens = n;
    batch.token = const_cast<llama_token *>(toks.data());
    batch.embd = nullptr;
    batch.pos = pos.data();
    batch.n_seq_id = n_seq.data();
    batch.seq_id = seq_ptrs.data();
    batch.logits = logits.data();

    return llama_decode(ctx, batch);
}

}  // namespace

void install_logger() {
    static std::once_flag once;
    std::call_once(once, [] { llama_log_set(log_callback, nullptr); });
}

std::string dump_log() {
    std::lock_guard<std::mutex> lock(g_log_mutex);
    std::string out;
    for (const auto & line : g_log_lines) {
        out += line;
        out += '\n';
    }
    return out;
}

void clear_log() {
    std::lock_guard<std::mutex> lock(g_log_mutex);
    g_log_lines.clear();
}

size_t utf8_complete_prefix(const std::string & s) {
    size_t i = 0;
    while (i < s.size()) {
        const unsigned char c = (unsigned char) s[i];
        size_t len;
        if (c < 0x80) len = 1;
        else if ((c >> 5) == 0x6) len = 2;
        else if ((c >> 4) == 0xE) len = 3;
        else if ((c >> 3) == 0x1E) len = 4;
        else len = 1;  // 非法首字节，按单字节放行
        if (i + len > s.size()) return i;
        i += len;
    }
    return i;
}

Session * load(const std::string & path, int n_ctx, int n_threads) {
    if (path.empty()) return nullptr;

    install_logger();
    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;  // 纯 CPU
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;

    llama_model * model = llama_model_load_from_file(path.c_str(), mparams);
    if (!model) return nullptr;

    const llama_vocab * vocab = llama_model_get_vocab(model);
    if (!vocab) {
        llama_model_free(model);
        return nullptr;
    }

    auto * s = new Session();
    s->model = model;
    s->vocab = vocab;
    s->n_ctx = n_ctx > 0 ? n_ctx : 2048;
    s->n_threads = n_threads > 0 ? n_threads : 4;
    return s;
}

int32_t count_tokens(Session * s, const std::string & text) {
    if (!s || !s->vocab || text.empty()) return 0;
    std::vector<llama_token> toks(text.size() + 8);
    int32_t n = llama_tokenize(s->vocab, text.c_str(), (int32_t) text.size(), toks.data(),
                               (int32_t) toks.size(), false, true);
    if (n < 0) {
        toks.resize(-n);
        n = llama_tokenize(s->vocab, text.c_str(), (int32_t) text.size(), toks.data(),
                           (int32_t) toks.size(), false, true);
    }
    return n < 0 ? -1 : n;
}

std::string info(Session * s) {
    if (!s || !s->model) return "未加载";
    char buf[256];
    snprintf(buf, sizeof(buf), "参数量 %.2fB · 词表 %d · 上下文 %d",
             (double) llama_model_n_params(s->model) / 1e9, llama_vocab_n_tokens(s->vocab),
             s->n_ctx);
    return std::string(buf);
}

void cancel(Session * s) {
    if (s) s->cancel.store(true);
}

void release(Session * s) {
    if (!s) return;
    if (s->model) llama_model_free(s->model);
    delete s;
    llama_backend_free();
}

bool generate(Session * s, const std::vector<ChatTurn> & history, const GenParams & params,
              const TokenCb & on_token) {
    if (!s || !s->model) return false;

    bool expected = false;
    if (!s->busy.compare_exchange_strong(expected, true)) return false;
    s->cancel.store(false);

    bool ok = true;

    // ---- chat template（整段历史一起套模板）----
    const char * tmpl = llama_model_chat_template(s->model, nullptr);
    if (!tmpl) tmpl = "chatml";

    std::vector<llama_chat_message> msgs;
    msgs.reserve(history.size());
    size_t total_chars = 0;
    for (const auto & t : history) {
        msgs.push_back({t.role.c_str(), t.content.c_str()});
        total_chars += t.role.size() + t.content.size();
    }
    std::vector<char> formatted(total_chars * 2 + 1024);
    int n_fmt = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, formatted.data(),
                                          (int32_t) formatted.size());
    if (n_fmt > (int) formatted.size()) {
        formatted.resize(n_fmt);
        n_fmt = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, formatted.data(),
                                          (int32_t) formatted.size());
    }
    std::string prompt = (n_fmt > 0) ? std::string(formatted.data(), n_fmt) : std::string();
    if (prompt.empty()) {
        for (const auto & t : history) {
            prompt += t.role + ": " + t.content + "\n";
        }
    }

    // ---- tokenize ----
    const int cap = (int) prompt.size() + 16;
    std::vector<llama_token> tokens(cap);
    int n_tok = llama_tokenize(s->vocab, prompt.c_str(), (int32_t) prompt.size(), tokens.data(),
                               cap, true, true);
    if (n_tok < 0) {
        tokens.resize(-n_tok);
        n_tok = llama_tokenize(s->vocab, prompt.c_str(), (int32_t) prompt.size(), tokens.data(),
                               (int32_t) tokens.size(), true, true);
    }
    if (n_tok <= 0) {
        s->busy.store(false);
        return false;
    }
    tokens.resize(n_tok);

    // ---- context 与采样器（每次生成独立，结束即释放）----
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t) s->n_ctx;
    cparams.n_batch = 512;
    cparams.n_ubatch = 512;
    cparams.n_threads = s->n_threads;
    cparams.n_threads_batch = s->n_threads;
    llama_context * ctx = llama_init_from_model(s->model, cparams);
    if (!ctx) {
        s->busy.store(false);
        return false;
    }

    llama_sampler_chain_params sp = llama_sampler_chain_default_params();
    sp.no_perf = true;
    llama_sampler * smpl = llama_sampler_chain_init(sp);
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(params.top_k));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(params.top_p, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(params.temperature));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist((uint32_t) time(nullptr)));

    // ---- 提示词分块喂入 ----
    int n_past = 0;
    const int chunk = 256;
    bool failed = false;
    for (int i = 0; i < n_tok; i += chunk) {
        if (s->cancel.load()) {
            failed = true;
            break;
        }
        const int n = std::min(chunk, n_tok - i);
        std::vector<llama_token> part(tokens.begin() + i, tokens.begin() + i + n);
        if (decode_chunk(ctx, part, n_past, i + n >= n_tok) != 0) {
            failed = true;
            break;
        }
        n_past += n;
    }

    // ---- 逐 token 生成 ----
    if (!failed) {
        std::vector<char> piece(512);
        std::string pending;
        for (int i = 0; i < params.max_tokens; i++) {
            if (s->cancel.load()) break;
            if (n_past >= s->n_ctx - 1) break;

            llama_token id = llama_sampler_sample(smpl, ctx, -1);
            llama_sampler_accept(smpl, id);
            if (llama_vocab_is_eog(s->vocab, id)) break;

            int np = llama_token_to_piece(s->vocab, id, piece.data(), (int32_t) piece.size(), 0,
                                          false);
            if (np > 0) pending.append(piece.data(), (size_t) np);

            const size_t cut = utf8_complete_prefix(pending);
            if (cut > 0) {
                if (on_token) on_token(pending.substr(0, cut));
                pending.erase(0, cut);
            }

            std::vector<llama_token> one = {id};
            if (decode_chunk(ctx, one, n_past, true) != 0) {
                failed = true;
                break;
            }
            n_past++;
        }
        if (!pending.empty() && on_token) on_token(pending);
    }

    ok = !failed;
    llama_sampler_free(smpl);
    llama_free(ctx);
    s->busy.store(false);
    return ok;
}

}  // namespace lmcore
