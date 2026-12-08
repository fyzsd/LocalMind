package app.localmind

/**
 * 流式 CoT（思维链）过滤器。
 *
 * Qwen3 会把内部推理包在 think 标签里。逐 token 回调时，
 * 标签很可能被切成多个片段（例如 "<thi" + "nk>"），所以不能简单做字符串替换，
 * 必须把可能是标签前缀的尾巴扣住，等下一个片段再判断。
 *
 * [feed] 返回"可以显示给用户"的新增文本；[finish] 在生成结束时把残留吐出来。
 */
class ThinkFilter(
    private val openTag: String = "\u003Cthink\u003E",
    private val closeTag: String = "\u003C/think\u003E",
) {
    private val buffer = StringBuilder()

    /** 被过滤掉的思考内容（默认不显示，留着以后做"展开推理"）。 */
    val reasoning = StringBuilder()

    private var inThinking = false

    fun feed(chunk: String): String {
        buffer.append(chunk)
        val out = StringBuilder()

        while (true) {
            if (!inThinking) {
                val idx = buffer.indexOf(openTag)
                if (idx >= 0) {
                    out.append(buffer, 0, idx)
                    buffer.delete(0, idx + openTag.length)
                    inThinking = true
                } else {
                    val keep = suffixPrefixOverlap(buffer, openTag)
                    out.append(buffer, 0, buffer.length - keep)
                    buffer.delete(0, buffer.length - keep)
                    break
                }
            } else {
                val idx = buffer.indexOf(closeTag)
                if (idx >= 0) {
                    reasoning.append(buffer, 0, idx)
                    buffer.delete(0, idx + closeTag.length)
                    inThinking = false
                } else {
                    val keep = suffixPrefixOverlap(buffer, closeTag)
                    reasoning.append(buffer, 0, buffer.length - keep)
                    buffer.delete(0, buffer.length - keep)
                    break
                }
            }
        }
        return out.toString()
    }

    /** 生成结束：把还扣着的尾巴处理掉。 */
    fun finish(): String {
        val rest = buffer.toString()
        buffer.clear()
        if (inThinking) {
            reasoning.append(rest)
            return ""
        }
        return rest
    }

    /** buffer 末尾有 k 个字符正好是 tag 的前缀时，返回最大的 k（最多 tag.length - 1）。 */
    private fun suffixPrefixOverlap(text: CharSequence, tag: String): Int {
        val max = minOf(tag.length - 1, text.length)
        outer@ for (k in max downTo 1) {
            for (i in 0 until k) {
                if (text[text.length - k + i] != tag[i]) continue@outer
            }
            return k
        }
        return 0
    }
}
