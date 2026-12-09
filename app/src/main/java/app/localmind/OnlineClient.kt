package app.localmind

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 可选的「在线模型」通道：OpenAI 兼容的 /chat/completions（SSE 流式）。
 *
 * 默认关闭，配置写在 localmind.json 的 online 段。密钥是明文存在用户自己可见的文件里，
 * 不上传、不硬编码进代码。
 */
object OnlineClient {

    class Failure(message: String) : Exception(message)

    fun stream(
        cfg: LlamaConfig,
        messages: List<Pair<String, String>>,
        cancelled: AtomicBoolean,
        onToken: (String) -> Unit,
    ) {
        if (!cfg.onlineConfigured) {
            throw Failure("在线接口未配置：请在 localmind.json 填 online.base_url 与 online.model")
        }

        val endpoint = endpointOf(cfg.onlineBaseUrl)
        val body = JSONObject().apply {
            put("model", cfg.onlineModel)
            put("stream", true)
            put("temperature", cfg.temperature.toDouble())
            put("max_tokens", cfg.maxTokens)
            put("messages", JSONArray().apply {
                for ((role, content) in messages) {
                    put(JSONObject().apply {
                        put("role", role)
                        put("content", content)
                    })
                }
            })
        }.toString()

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = cfg.onlineTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "text/event-stream")
            if (cfg.onlineApiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${cfg.onlineApiKey}")
            }
        }

        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val err = runCatching {
                    (conn.errorStream ?: conn.inputStream)?.bufferedReader()?.use { it.readText() }
                }.getOrNull().orEmpty()
                throw Failure("HTTP $code${if (err.isBlank()) "" else "：" + err.take(300)}")
            }

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (!cancelled.get()) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val payload = line.removePrefix("data:").trim()
                    if (payload.isEmpty() || payload == "[DONE]") continue

                    val obj = runCatching { JSONObject(payload) }.getOrNull() ?: continue
                    val choices = obj.optJSONArray("choices") ?: continue
                    if (choices.length() == 0) continue
                    val delta = choices.optJSONObject(0)?.optJSONObject("delta") ?: continue
                    val content = delta.optString("content", "")
                    if (content.isNotEmpty()) onToken(content)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun endpointOf(base: String): String {
        val b = base.trim().trimEnd('/')
        return if (b.endsWith("/chat/completions")) b else "$b/chat/completions"
    }
}
