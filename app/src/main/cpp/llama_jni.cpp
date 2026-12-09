// JNI 薄包装：只做 jstring/jobject 与 C++ 的转换，推理逻辑全在 llama_core.cpp。

#include <jni.h>
#include <android/log.h>

#include <string>

#include "llama_core.h"

#define LOG_TAG "LlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::string to_std(JNIEnv * env, jstring s) {
    if (!s) return {};
    const char * c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

inline lmcore::Session * as_session(jlong h) { return reinterpret_cast<lmcore::Session *>(h); }

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_app_localmind_LlamaBridge_nativeLoadModel(JNIEnv * env, jobject /*thiz*/, jstring jpath,
                                               jint n_ctx, jint n_threads) {
    const std::string path = to_std(env, jpath);
    LOGI("loading model: %s", path.c_str());
    auto * s = lmcore::load(path, n_ctx, n_threads);
    if (!s) {
        LOGE("load failed: %s", path.c_str());
        return 0;
    }
    LOGI("loaded: %s", lmcore::info(s).c_str());
    return reinterpret_cast<jlong>(s);
}

JNIEXPORT jstring JNICALL
Java_app_localmind_LlamaBridge_nativeModelInfo(JNIEnv * env, jobject /*thiz*/, jlong handle) {
    return env->NewStringUTF(lmcore::info(as_session(handle)).c_str());
}

JNIEXPORT jint JNICALL
Java_app_localmind_LlamaBridge_nativeCountTokens(JNIEnv * env, jobject /*thiz*/, jlong handle,
                                                 jstring jtext) {
    auto * s = as_session(handle);
    if (!s) return -1;
    return lmcore::count_tokens(s, to_std(env, jtext));
}

JNIEXPORT jstring JNICALL
Java_app_localmind_LlamaBridge_nativeDumpLog(JNIEnv * env, jobject /*thiz*/) {
    return env->NewStringUTF(lmcore::dump_log().c_str());
}

JNIEXPORT void JNICALL
Java_app_localmind_LlamaBridge_nativeClearLog(JNIEnv * /*env*/, jobject /*thiz*/) {
    lmcore::clear_log();
}

JNIEXPORT void JNICALL
Java_app_localmind_LlamaBridge_nativeCancel(JNIEnv * /*env*/, jobject /*thiz*/, jlong handle) {
    lmcore::cancel(as_session(handle));
}

JNIEXPORT void JNICALL
Java_app_localmind_LlamaBridge_nativeFree(JNIEnv * /*env*/, jobject /*thiz*/, jlong handle) {
    lmcore::release(as_session(handle));
}

JNIEXPORT void JNICALL
Java_app_localmind_LlamaBridge_nativeGenerate(JNIEnv * env, jobject /*thiz*/, jlong handle,
                                              jobjectArray jroles, jobjectArray jcontents,
                                              jint max_tokens, jint top_k,
                                              jfloat top_p, jfloat temperature, jobject sink) {
    auto * s = as_session(handle);
    if (!s) return;

    jclass sink_cls = env->GetObjectClass(sink);
    jmethodID on_token = env->GetMethodID(sink_cls, "onToken", "(Ljava/lang/String;)V");
    if (!on_token) {
        LOGE("sink.onToken(Ljava/lang/String;)V not found");
        env->DeleteLocalRef(sink_cls);
        return;
    }

    const jsize n = env->GetArrayLength(jroles);
    if (n <= 0) {
        env->DeleteLocalRef(sink_cls);
        return;
    }
    std::vector<lmcore::ChatTurn> history;
    history.reserve((size_t) n);
    for (jsize i = 0; i < n; i++) {
        auto jr = (jstring) env->GetObjectArrayElement(jroles, i);
        auto jc = (jstring) env->GetObjectArrayElement(jcontents, i);
        history.push_back({to_std(env, jr), to_std(env, jc)});
        env->DeleteLocalRef(jr);
        env->DeleteLocalRef(jc);
    }

    lmcore::GenParams params;
    params.max_tokens = max_tokens;
    params.top_k = top_k;
    params.top_p = top_p;
    params.temperature = temperature;
    lmcore::generate(s, history, params, [&](const std::string & piece) {
        jstring js = env->NewStringUTF(piece.c_str());
        env->CallVoidMethod(sink, on_token, js);
        env->DeleteLocalRef(js);
    });

    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
    env->DeleteLocalRef(sink_cls);
}

}  // extern "C"
