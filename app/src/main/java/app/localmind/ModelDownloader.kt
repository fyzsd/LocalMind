package app.localmind

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** 内置模型目录中的一条：带多个下载地址（主站 + 镜像）。 */
data class ModelPreset(
    val id: String,
    val name: String,
    val note: String,
    /** 机型/内存提示，如「需要 16G 内存，质量最好」，在模型库名称下方浅灰显示。 */
    val memory: String = "",
    val file: String,
    val sizeMb: Int,
    val urls: List<String>,
) {
    companion object {
        fun loadAll(context: Context): List<ModelPreset> = runCatching {
            val text = context.assets.open("models.json").bufferedReader().use { it.readText() }
            val arr = org.json.JSONObject(text).getJSONArray("models")
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val u = o.getJSONArray("urls")
                ModelPreset(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    note = o.optString("note", ""),
                    memory = o.optString("memory", ""),
                    file = o.getString("file"),
                    sizeMb = o.optInt("size_mb", 0),
                    urls = (0 until u.length()).map { u.getString(it) },
                )
            }
        }.getOrElse { emptyList() }
    }
}

/**
 * 模型下载器。
 *
 * 策略：先对每个地址做"前 1MB 测速"，主站超过 3 秒就静默改用镜像；
 * 选中的地址中途失败，再按顺序试剩下的。界面上不暴露具体走了哪个源。
 */
class ModelDownloader(private val context: Context) {

    class DownloadFailed(message: String) : Exception(message)

    private companion object {
        const val PROBE_BYTES = 1L shl 20       // 1 MB
        const val PROBE_TIMEOUT_MS = 3_000L     // 超过 3 秒判定为慢
        const val MIN_VALID = 1L shl 20
    }

    fun targetFile(preset: ModelPreset): File =
        File(File(context.filesDir, "models").apply { mkdirs() }, preset.file)

    /**
     * @param onProgress (已下载字节, 总字节；总字节未知时 -1)
     */
    fun download(
        preset: ModelPreset,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean = { false },
    ): File {
        val target = targetFile(preset)
        if (target.isFile && target.length() > MIN_VALID) return target

        val ordered = orderBySpeed(preset.urls)
        val errs = StringBuilder()

        ordered.forEach { url ->
            if (isCancelled()) throw DownloadFailed("已取消")
            try {
                downloadOne(url, target, onProgress, isCancelled)
                if (target.isFile && target.length() > MIN_VALID) return target
                errs.append("下载不完整；")
            } catch (t: Throwable) {
                errs.append((t.message ?: t.javaClass.simpleName) + "；")
                target.delete()
                File(target.parentFile, target.name + ".part").delete()
            }
        }
        throw DownloadFailed(errs.toString().ifEmpty { "没有可用下载地址" })
    }

    /** 按"前 1MB 用时"排序，快的在前；超过阈值的排到后面。 */
    private fun orderBySpeed(urls: List<String>): List<String> {
        val measured = urls.map { url ->
            url to runCatching { probeMillis(url) }.getOrDefault(Long.MAX_VALUE)
        }
        // 3 秒以内按实测速度排；都不达标时按实测值从快到慢
        return measured.sortedBy { it.second }.map { it.first }
    }

    /** 拉取前 1MB 计时；失败返回 MAX_VALUE。 */
    private fun probeMillis(urlText: String): Long {
        val conn = (URL(urlText).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 6_000
            instanceFollowRedirects = true
            setRequestProperty("Range", "bytes=0-${PROBE_BYTES - 1}")
            setRequestProperty("User-Agent", "LocalMind/1.0")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw DownloadFailed("HTTP $code")
            val start = System.currentTimeMillis()
            var read = 0L
            conn.inputStream.use { input ->
                val buf = ByteArray(1 shl 16)
                while (read < PROBE_BYTES) {
                    val n = input.read(buf)
                    if (n < 0) break
                    read += n
                }
            }
            val cost = System.currentTimeMillis() - start
            if (read <= 0) throw DownloadFailed("测速无数据")
            return if (cost <= PROBE_TIMEOUT_MS) cost else cost + 100_000  // 慢源排后面
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadOne(
        urlText: String,
        target: File,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val conn = (URL(urlText).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "LocalMind/1.0")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw DownloadFailed("HTTP $code")
            val total = conn.contentLengthLong
            val tmp = File(target.parentFile, target.name + ".part")
            var written = 0L
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var last = 0L
                    while (true) {
                        if (isCancelled()) throw DownloadFailed("已取消")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        if (written - last > (2L shl 20)) {
                            last = written
                            onProgress(written, total)
                        }
                    }
                }
            }
            onProgress(written, total)
            if (total > 0 && written != total) throw DownloadFailed("大小不符 $written/$total")
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } finally {
            conn.disconnect()
        }
    }
}
