package app.localmind

/**
 * llama.cpp 的 JNI 门面。所有 native 方法都在 [LlamaJNI] 里实现
 * （app/src/main/cpp/llama_jni.cpp）。
 */
object LlamaBridge {

    init {
        System.loadLibrary("localmind_llama")
    }

    /** 生成过程的回调，可能在后台线程被调用。 */
    fun interface TokenSink {
        fun onToken(piece: String)
    }

    /**
     * 加载 GGUF 模型。
     * @return native handle，0 表示失败。
     */
    external fun nativeLoadModel(path: String, nCtx: Int, nThreads: Int): Long

    /** 返回描述模型规模的一行文本。 */
    external fun nativeModelInfo(handle: Long): String

    /** 同步生成；必须在后台线程调用，结束后才返回。 */
    external fun nativeGenerate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        maxTokens: Int,
        topK: Int,
        topP: Float,
        temperature: Float,
        sink: TokenSink,
    )

    /** 请求中止当前生成（异步生效）。 */
    external fun nativeCancel(handle: Long)

    /** 用模型分词器数 token；-1 表示不可用。 */
    external fun nativeCountTokens(handle: Long, text: String): Int

    /** 取 native 侧日志（llama.cpp / ggml 的输出）。 */
    external fun nativeDumpLog(): String

    /** 清空 native 日志缓冲。 */
    external fun nativeClearLog()

    /** 释放模型与 native 资源。 */
    external fun nativeFree(handle: Long)
}
