package app.localmind

/**
 * 对话历史 + 基于 token 阈值的滑动窗口。
 *
 * 规则（优先级从高到低）：
 * 1. 系统预设始终保留，永不被裁掉；
 * 2. 最近 [keepRecentTurns] 轮对话始终保留；
 * 3. 剩余预算不足时，从最旧的一轮开始整轮丢弃；
 * 4. 每条消息额外按 [perMessageOverhead] 个 token 计入模板开销。
 *
 * token 数由外部注入（[countTokens]）：本地模型用真实分词器，在线模式用估算。
 */
class ChatHistory(
    private val countTokens: (String) -> Int,
    private val keepRecentTurns: Int = 3,
    private val perMessageOverhead: Int = 4,
) {
    data class Turn(val user: String, var assistant: String? = null)

    var systemPrompt: String? = null
        set(value) {
            field = value?.takeIf { it.isNotBlank() }
        }

    private val turns = ArrayDeque<Turn>()

    fun size(): Int = turns.size

    fun clear() = turns.clear()

    fun lastAssistant(): String? = turns.lastOrNull()?.assistant

    /** 开一轮：追加 user 消息，返回该轮引用（回复后调用 [complete]）。 */
    fun startTurn(user: String): Turn {
        val t = Turn(user)
        turns.addLast(t)
        return t
    }

    fun complete(turn: Turn, answer: String) {
        turn.assistant = answer
    }

    /** 撤销未完成的一轮（生成失败/取消时用）。 */
    fun abort(turn: Turn) {
        turns.remove(turn)
    }

    /**
     * 生成请求的消息序列：系统预设 + 经过滑动窗口裁剪的历史。
     *
     * @param budgetTokens 允许占用的 token 上限（通常是 n_ctx - max_output - 余量）
     */
    fun messagesForRequest(budgetTokens: Int): List<Pair<String, String>> {
        trim(budgetTokens)
        val out = ArrayList<Pair<String, String>>(turns.size * 2 + 1)
        systemPrompt?.let { out.add("system" to it) }
        for (t in turns) {
            out.add("user" to t.user)
            t.assistant?.let { out.add("assistant" to it) }
        }
        return out
    }

    /** 当前历史占用（含系统预设与每条消息开销）。 */
    fun usedTokens(): Int {
        var sum = 0
        systemPrompt?.let { sum += countTokens(it) + perMessageOverhead }
        for (t in turns) {
            sum += countTokens(t.user) + perMessageOverhead
            t.assistant?.let { sum += countTokens(it) + perMessageOverhead }
        }
        return sum
    }

    /** 裁剪到预算内；始终保持系统预设与最近 keepRecentTurns 轮。 */
    private fun trim(budgetTokens: Int) {
        while (usedTokens() > budgetTokens && turns.size > keepRecentTurns) {
            turns.removeFirst()
        }
    }
}
