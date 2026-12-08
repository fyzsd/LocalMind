package app.localmind

import android.content.Context
import org.json.JSONObject

/**
 * 推理配置。
 *
 * 优先级：`filesDir/localmind.json`（用户自己放的可覆盖） > 内置 `assets/localmind.json` > 代码默认值。
 * 这样"开箱即用"，同时留了不改包就能调参的口子。
 */
data class LlamaConfig(
    val nCtx: Int,
    val maxTokens: Int,
    val threads: Int,          // 0 = 按 CPU 核数自动决定
    val topK: Int,
    val topP: Float,
    val temperature: Float,
    val showReasoning: Boolean,
    val source: String,
) {
    companion object {
        private const val ASSET_NAME = "localmind.json"
        private const val OVERRIDE_NAME = "localmind.json"

        val DEFAULT = LlamaConfig(
            nCtx = 2048,
            maxTokens = 512,
            threads = 0,
            topK = 40,
            topP = 0.95f,
            temperature = 0.7f,
            showReasoning = false,
            source = "内置默认值",
        )

        fun load(context: Context): LlamaConfig {
            val override = java.io.File(context.filesDir, OVERRIDE_NAME)
            if (override.isFile) {
                runCatching { return parse(override.readText(), "应用私有目录") }
            }
            context.assets.open(ASSET_NAME).bufferedReader().use { reader ->
                return parse(reader.readText(), "内置 assets")
            }
        }

        private fun parse(json: String, source: String): LlamaConfig {
            val root = JSONObject(json)
            val inf = root.optJSONObject("inference")
            val ui = root.optJSONObject("ui")
            val base = DEFAULT
            return LlamaConfig(
                nCtx = inf?.optInt("n_ctx", base.nCtx) ?: base.nCtx,
                maxTokens = inf?.optInt("max_tokens", base.maxTokens) ?: base.maxTokens,
                threads = inf?.optInt("threads", base.threads) ?: base.threads,
                topK = inf?.optInt("top_k", base.topK) ?: base.topK,
                topP = (inf?.optDouble("top_p", base.topP.toDouble()) ?: base.topP.toDouble()).toFloat(),
                temperature = (inf?.optDouble("temperature", base.temperature.toDouble())
                    ?: base.temperature.toDouble()).toFloat(),
                showReasoning = ui?.optBoolean("show_reasoning", base.showReasoning) ?: base.showReasoning,
                source = source,
            )
        }
    }
}
