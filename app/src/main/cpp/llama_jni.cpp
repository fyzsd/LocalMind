// LocalMind JNI 桥：llama.cpp 最小可用封装
// 设计取舍：
//  - 只用稳定的公开 API，不调用任何 DEPRECATED 的 batch 助手；
//  - 每次生成新建 context + sampler，生成结束立刻释放（模型常驻，KV 不常驻），
//    这样完全绕开 KV cache 清理 API 的版本差异；
//  - 不做线程 Attach：生成在 Java 侧的后台线程上同步执行，env 天然有效。

#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "LlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct Session {
    llama_model * model = nullptr;
    const llama_vocab * vocab = nullptr;
    int n_ctx = 0;
    int n_threads = 4;
    std::atomic<bool> busy{false};
    std::atomic<bool> cancel{false};
};

std::string jstring_to_std(JNIEnv * env, jstring s) {
    if (!s) return {};
    const char * c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

// 用最朴素的 llama_batch 结构体提交，避免依赖新旧 batch 助手 API。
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

// 一个汉字的 UTF-8 字节可能被切成两个 token。这里只在凑齐完整字符后才回调 Java，
// 否则 NewStringUTF 会拿到非法序列，界面上就是乱码。
static size_t utf8_complete_prefix(const std::string & s) {
    size_t i = 0;
    while (i < s.size()) {
        const unsigned char c = (unsigned char) s[i];
        size_t len;
        if (c < 0x80) len = 1;
        else if ((c >> 5) == 0x6) len = 2;
        else if ((c >> 4) == 0xE) len = 3;
        else if ((c >> 3) == 0x1E) len = 4;
        else len = 1;  // 非法首字节：当作单字节丢弃
        if (i + len > s.size()) return i;  // 尾部不完整，留到下次
        i += len;
    }
    return i;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_app_localmind_LlamaBridge_nativeLoadModel(JNIEnv * env, jobject /*thiz*/, jstring jpath,
                                               jint n_ctx, jint n_threads) {
    std::string path = jstring_to_std(env, jpath);
    if (path.empty()) {
        LOGE("empty model path");
        return 0;
    }

    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;  // 纯 CPU；后续可加 Vulkan 后端
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;  // 直接 mmap 权重，省一份内存拷贝

    LOGI("loading model: %s", path.c_str());
    llama_model * model = llama_model_load_from_file(path.c_str(), mparams);
    if (!model) {
        LOGE("llama_model_load_from_file failed");
        return 0;
    }

    const llama_vocab * vocab = llama_model_get_vocab(model);
    if (!vocab) {
        LOGE("no vocab");
        llama_model_free(model);
        return 0;
    }

    auto * s = new Session();
    s->model = model;
    s->vocab = vocab;
    s->n_ctx = n_ctx > 0 ? n_ctx : 2048;
    s->n_threads = n_threads > 0 ? n_threads : 4;

    LOGI("model loaded: n_params=%llu n_vocab=%d", (unsigned long long) llama_model_n_params(model),
         llama_vocab_n_tokens(vocab));
    return reinterpret_cast<jlong>(s);
}

JNIEXPORT jstring JNICALL
Java_app_localmind_LlamaBridge_nativeModelInfo(JNIEnv * env, jobject /*thiz*/, jlong handle) {
    auto * s = reinterpret_cast<Session *>(handle);
    if (!s || !s->model) return env->NewStringUTF("未加载");

    char buf[256];
    snprintf(buf, sizeof(buf), "参数量 %.2fB · 词表 %d · 上下文 %d",
             (double) llama_model_n_params(s->model) / 1e9,
             llama_vocab_n_tokens(s->vocab), s->n_ctx);
    return env->NewStringUTF(buf);
}

JNIEXPORT void JNICALL
Java_app_localmind_LlamaBridge_nativeCancel(JNIEnv * /*env*/, jobject /*thiz*/, jlong handle) {
    auto * s = reinterpret_cast<Session *>(handle);
    if (s) s->cancel.store(true);
}

JNIEXPORT void JNICALL
Java_app_localmind_LlamaBridge_nativeFree(JNIEnv * /*env*/, jobject /*thiz*/, jlong handle) {
    auto * s = reinterpret_cast<Session *>(handle);
    if (!s) return;
    if (s->model) llama_model_free(s->model);
    delete s;
    llama_backend_free();
}

JNIEXPORT void JNICALL
Java_app_localmind_LlamaBridge_nativeGenerate(JNIEnv * env, jobject /*thiz*/, jlong handle,
                                              jstring jprompt, jint max_tokens, jobject sink) {
    auto * s = reinterpret_cast<Session *>(handle);
    if (!s || !s->model) return;

    bool expected = false;
    if (!s->busy.compare_exchange_strong(expected, true)) {
        LOGE("generate called while busy");
        return;
    }
    s->cancel.store(false);

    jclass sink_cls = env->GetObjectClass(sink);
    jmethodID on_token = env->GetMethodID(sink_cls, "onToken", "(Ljava/lang/String;)V");
    if (!on_token) {
        LOGE("sink.onToken not found");
        env->DeleteLocalRef(sink_cls);
        s->busy.store(false);
        return;
    }

    std::string user_text = jstring_to_std(env, jprompt);

    // ---- 套用模型自带的 chat template ----
    const char * tmpl = llama_model_chat_template(s->model, nullptr);
    if (!tmpl) tmpl = "chatml";
    llama_chat_message msg = {"user", user_text.c_str()};
    std::vector<char> formatted(user_text.size() * 2 + 512);
    int n_fmt = llama_chat_apply_template(tmpl, &msg, 1, true, formatted.data(),
                                          (int32_t) formatted.size());
    if (n_fmt > (int) formatted.size()) {
        formatted.resize(n_fmt);
        n_fmt = llama_chat_apply_template(tmpl, &msg, 1, true, formatted.data(),
                                          (int32_t) formatted.size());
    }
    std::string prompt = (n_fmt > 0) ? std::string(formatted.data(), n_fmt) : user_text;

    // ---- tokenize ----
    const int n_prompt_max = (int) prompt.size() + 16;
    std::vector<llama_token> tokens(n_prompt_max);
    int n_tok = llama_tokenize(s->vocab, prompt.c_str(), (int32_t) prompt.size(), tokens.data(),
                               n_prompt_max, true, true);
    if (n_tok < 0) {
        tokens.resize(-n_tok);
        n_tok = llama_tokenize(s->vocab, prompt.c_str(), (int32_t) prompt.size(), tokens.data(),
                               (int32_t) tokens.size(), true, true);
    }
    if (n_tok <= 0) {
        LOGE("tokenize failed: %d", n_tok);
        env->DeleteLocalRef(sink_cls);
        s->busy.store(false);
        return;
    }
    tokens.resize(n_tok);
    LOGI("prompt tokens: %d", n_tok);

    // ---- 建 context（每次生成独立，结束即释放）----
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t) s->n_ctx;
    cparams.n_batch = 512;
    cparams.n_ubatch = 512;
    cparams.n_threads = s->n_threads;
    cparams.n_threads_batch = s->n_threads;
    llama_context * ctx = llama_init_from_model(s->model, cparams);
    if (!ctx) {
        LOGE("llama_init_from_model failed");
        env->DeleteLocalRef(sink_cls);
        s->busy.store(false);
        return;
    }

    llama_sampler_chain_params sp = llama_sampler_chain_default_params();
    sp.no_perf = true;
    llama_sampler * smpl = llama_sampler_chain_init(sp);
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.95f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist((uint32_t) time(nullptr)));

    // ---- 提示词分块喂入 ----
    const int batch = 256;
    int n_past = 0;
    bool failed = false;
    for (int i = 0; i < n_tok; i += batch) {
        if (s->cancel.load()) { failed = true; break; }
        int n = std::min(batch, n_tok - i);
        std::vector<llama_token> chunk(tokens.begin() + i, tokens.begin() + i + n);
        if (decode_chunk(ctx, chunk, n_past, i + n >= n_tok) != 0) {
            LOGE("prompt decode failed at %d", i);
            failed = true;
            break;
        }
        n_past += n;
    }

    // ---- 逐 token 生成并回调 ----
    std::vector<char> piece(256);
    std::string pending;
    if (!failed) {
        for (int i = 0; i < max_tokens; i++) {
            if (s->cancel.load()) break;
            if (n_past >= s->n_ctx - 1) {
                LOGI("context full");
                break;
            }
            llama_token id = llama_sampler_sample(smpl, ctx, -1);
            llama_sampler_accept(smpl, id);
            if (llama_vocab_is_eog(s->vocab, id)) break;

            int np = llama_token_to_piece(s->vocab, id, piece.data(), (int32_t) piece.size(), 0, false);
            if (np <= 0) np = 0;
            pending.append(piece.data(), (size_t) np);

            const size_t cut = utf8_complete_prefix(pending);
            if (cut > 0) {
                jstring js = env->NewStringUTF(pending.substr(0, cut).c_str());
                env->CallVoidMethod(sink, on_token, js);
                env->DeleteLocalRef(js);
                pending.erase(0, cut);
            }

            std::vector<llama_token> one = {id};
            if (decode_chunk(ctx, one, n_past, true) != 0) {
                LOGE("decode failed at token %d", i);
                break;
            }
            n_past++;
        }
    }

    if (!pending.empty()) {
        jstring js = env->NewStringUTF(pending.c_str());
        env->CallVoidMethod(sink, on_token, js);
        env->DeleteLocalRef(js);
        pending.clear();
    }

    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }

    llama_sampler_free(smpl);
    llama_free(ctx);
    env->DeleteLocalRef(sink_cls);
    s->busy.store(false);
}

}  // extern "C"
