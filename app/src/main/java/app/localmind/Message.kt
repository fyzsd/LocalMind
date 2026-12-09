package app.localmind

/** 一条对话消息。 */
data class Message(
    val id: Long,
    val role: Role,
    var text: String,
    var streaming: Boolean = false,
    /** 回复来源标注，如「deepseek-chat · 在线」「Qwen3-8B.gguf · 本地」 */
    var source: String = "",
    /** 思维链内容（已剥掉 think 标签），默认不显示。 */
    var reasoning: String = "",
    /** 这条消息的思考过程是否展开。 */
    var cotExpanded: Boolean = false,
) {
    enum class Role { USER, ASSISTANT, SYSTEM }
}
