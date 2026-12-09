package app.localmind

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 推理配置。
 *
 * 优先级：`filesDir/localmind.json`（用户自己放的可覆盖） > 内置 `assets/localmind.json` > 代码默认值。
 * 这样"开箱即用"，同时留了不改包就能调参的口子。
 */
/** 在线接口预设：默认 DeepSeek，可在 localmind.json 的 online.presets 里增删改。 */
data class OnlinePreset(
    val id: String,
    val name: String,
    val baseUrl: String,
    val model: String,
)

data class LlamaConfig(
    val nCtx: Int,
    val maxTokens: Int,
    val threads: Int,          // 0 = 按 CPU 核数自动决定
    val topK: Int,
    val topP: Float,
    val temperature: Float,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val showReasoning: Boolean,
    val source: String,
    // ---- 在线通道（可选，默认关闭）----
    val onlineEnabled: Boolean = false,
    val onlineBaseUrl: String = "",
    val onlineApiKey: String = "",
    val onlineModel: String = "",
    val onlineTimeoutMs: Int = 60_000,
    // 当前选中的预设 id；"custom" 表示用户自己填的接口
    val onlinePresetId: String = DEFAULT_ONLINE_PRESET_ID,
    val onlinePresets: List<OnlinePreset> = DEFAULT_ONLINE_PRESETS,
) {
    val onlineConfigured: Boolean
        get() = onlineBaseUrl.isNotBlank() && onlineModel.isNotBlank()
    companion object {
        const val DEFAULT_SYSTEM_PROMPT = "你是一个乐于助人的中文助手，回答要准确、简洁。"
        const val DEFAULT_ONLINE_BASE_URL = "https://api.deepseek.com/v1"
        const val DEFAULT_ONLINE_MODEL = "deepseek-chat"

        /**
         * 只填了 API Key、没填地址/模型时回落到默认在线接口，
         * 避免保存出一份「有 key 但永远不可用」的配置。
         * 地址没写协议头时补 https://，末尾斜杠统一去掉。
         */
        fun normalizeBaseUrl(raw: String): String {
            val t = raw.trim().ifBlank { DEFAULT_ONLINE_BASE_URL }
            val withScheme = if (t.contains("://")) t else "https://$t"
            return withScheme.trimEnd('/')
        }

        fun normalizedOnline(baseUrl: String, model: String): Pair<String, String> =
            normalizeBaseUrl(baseUrl) to model.trim().ifBlank { DEFAULT_ONLINE_MODEL }

        const val DEFAULT_ONLINE_PRESET_ID = "deepseek"
        const val ONLINE_PRESET_CUSTOM = "custom"

        /** 内置预设；外部配置里的 online.presets 会整体替换它，方便自己加服务商。 */
        val DEFAULT_ONLINE_PRESETS: List<OnlinePreset> = listOf(
            OnlinePreset("deepseek", "DeepSeek", DEFAULT_ONLINE_BASE_URL, DEFAULT_ONLINE_MODEL),
            OnlinePreset("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
            OnlinePreset("kimi", "Kimi", "https://api.moonshot.cn/v1", "moonshot-v1-8k"),
            OnlinePreset("siliconflow", "硅基流动", "https://api.siliconflow.cn/v1", "deepseek-ai/DeepSeek-V3"),
        )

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

        /** 用户可见、可直接编辑的配置文件路径（Android/data 下，无需任何权限）。 */
        fun externalPath(context: Context): java.io.File? =
            context.getExternalFilesDir(null)?.let { java.io.File(it, OVERRIDE_NAME) }

        fun load(context: Context): LlamaConfig {
            // 内置 assets 是基线（APK 里烧好的默认配置）
            val base = runCatching {
                context.assets.open(ASSET_NAME).bufferedReader().use { parse(it.readText(), "内置 assets") }
            }.getOrDefault(DEFAULT)

            // 用户可见的外部文件只覆盖它自己写了的字段
            val external = externalPath(context)
            if (external != null && external.isFile) {
                val parsed = runCatching {
                    parse(external.readText(), external.absolutePath, base)
                }.getOrNull()

                if (parsed != null) {
                    // 旧版本（0.4.x）留下的空 online 段会把内置配置顶掉：
                    // 外部没配接口、但 APK 里配好了 → 以内置为准，并顺手把文件补齐。
                    if (!parsed.onlineConfigured && base.onlineConfigured) {
                        runCatching { external.writeText(toJson(base)) }
                        return base
                    }
                    return parsed
                }
            }
            return base
        }

        /** 把当前配置写回用户可见的位置。 */
        fun save(context: Context, cfg: LlamaConfig): Boolean {
            val target = externalPath(context) ?: return false
            return runCatching {
                target.parentFile?.mkdirs()
                target.writeText(toJson(cfg))
                true
            }.getOrDefault(false)
        }

        private fun toJson(cfg: LlamaConfig): String {
            val json = JSONObject().apply {
                put("schema", 1)
                put("inference", JSONObject().apply {
                    put("n_ctx", cfg.nCtx)
                    put("max_tokens", cfg.maxTokens)
                    put("threads", cfg.threads)
                    put("top_k", cfg.topK)
                    put("top_p", cfg.topP.toDouble())
                    put("temperature", cfg.temperature.toDouble())
                    put("system_prompt", cfg.systemPrompt)
                })
                put("online", JSONObject().apply {
                    put("enabled", cfg.onlineEnabled)
                    put("preset", cfg.onlinePresetId)
                    put("base_url", cfg.onlineBaseUrl)
                    put("api_key", cfg.onlineApiKey)
                    put("model", cfg.onlineModel)
                    put("timeout_ms", cfg.onlineTimeoutMs)
                    put("presets", JSONArray().apply {
                        for (p in cfg.onlinePresets) {
                            put(JSONObject().apply {
                                put("id", p.id)
                                put("name", p.name)
                                put("base_url", p.baseUrl)
                                put("model", p.model)
                            })
                        }
                    })
                })
                put("ui", JSONObject().put("show_reasoning", cfg.showReasoning))
            }
            return json.toString(2)
        }

        /** 外部 json 里的 online.presets；没有或全是坏条目时返回 null，沿用基线预设。 */
        private fun parsePresets(arr: org.json.JSONArray?): List<OnlinePreset>? {
            if (arr == null || arr.length() == 0) return null
            val out = ArrayList<OnlinePreset>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val baseUrl = o.optString("base_url", "").trim()
                val model = o.optString("model", "").trim()
                if (baseUrl.isBlank() || model.isBlank()) continue
                val id = o.optString("id", "").trim().ifBlank { "preset$i" }
                val name = o.optString("name", "").trim().ifBlank { id }
                out.add(OnlinePreset(id, name, normalizeBaseUrl(baseUrl), model))
            }
            return out.ifEmpty { null }
        }

        private fun parse(json: String, source: String, base: LlamaConfig = DEFAULT): LlamaConfig {
            val root = JSONObject(json)
            val inf = root.optJSONObject("inference")
            val ui = root.optJSONObject("ui")
            val online = root.optJSONObject("online")
            return LlamaConfig(
                nCtx = inf?.optInt("n_ctx", base.nCtx) ?: base.nCtx,
                maxTokens = inf?.optInt("max_tokens", base.maxTokens) ?: base.maxTokens,
                threads = inf?.optInt("threads", base.threads) ?: base.threads,
                topK = inf?.optInt("top_k", base.topK) ?: base.topK,
                topP = (inf?.optDouble("top_p", base.topP.toDouble()) ?: base.topP.toDouble()).toFloat(),
                temperature = (inf?.optDouble("temperature", base.temperature.toDouble())
                    ?: base.temperature.toDouble()).toFloat(),
                systemPrompt = (inf ?: root).optString("system_prompt", base.systemPrompt)
                    ?.takeIf { it.isNotBlank() } ?: base.systemPrompt,
                showReasoning = ui?.optBoolean("show_reasoning", base.showReasoning) ?: base.showReasoning,
                source = source,
                onlineEnabled = online?.optBoolean("enabled", false) ?: false,
                // 手写的 json 可能漏了 https:// 或末尾带斜杠，这里统一规整；空值保持空。
                onlineBaseUrl = online?.optString("base_url", "").orEmpty().let {
                    if (it.isBlank()) "" else normalizeBaseUrl(it)
                },
                onlineApiKey = online?.optString("api_key", "").orEmpty().trim(),
                onlineModel = online?.optString("model", "").orEmpty().trim(),
                onlineTimeoutMs = online?.optInt("timeout_ms", 60_000) ?: 60_000,
                onlinePresetId = online?.optString("preset", "").orEmpty().ifBlank { base.onlinePresetId },
                onlinePresets = parsePresets(online?.optJSONArray("presets")) ?: base.onlinePresets,
            )
        }
    }
}
