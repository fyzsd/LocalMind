package app.localmind

/** 一条对话消息。 */
data class Message(
    val id: Long,
    val role: Role,
    var text: String,
    var streaming: Boolean = false,
) {
    enum class Role { USER, ASSISTANT, SYSTEM }
}
