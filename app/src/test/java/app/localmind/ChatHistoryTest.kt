package app.localmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHistoryTest {

    /** 极简计数器：按字符数算，便于断言精确值。 */
    private fun counter(s: String): Int = s.length

    private fun history(keep: Int = 3) = ChatHistory(countTokens = ::counter, keepRecentTurns = keep)

    @Test
    fun `系统预设永远保留`() {
        val h = history()
        h.systemPrompt = "你是助手"
        repeat(10) { h.startTurn("问题$it") }
        val msgs = h.messagesForRequest(budgetTokens = 30)
        assertEquals("system", msgs.first().first)
        assertEquals("你是助手", msgs.first().second)
    }

    @Test
    fun `最近三轮始终保留`() {
        val h = history()
        repeat(6) { i ->
            val t = h.startTurn("Q$i")
            h.complete(t, "A$i")
        }
        val msgs = h.messagesForRequest(budgetTokens = 1)  // 预算故意极小
        assertTrue(msgs.any { it.second == "Q5" })
        assertTrue(msgs.any { it.second == "Q4" })
        assertTrue(msgs.any { it.second == "Q3" })
        // 更早的被丢
        assertTrue(msgs.none { it.second == "Q2" })
    }

    @Test
    fun `预算充足时全部保留`() {
        val h = history()
        repeat(3) { i ->
            val t = h.startTurn("Q$i")
            h.complete(t, "A$i")
        }
        val msgs = h.messagesForRequest(budgetTokens = 10_000)
        assertEquals(6, msgs.size)  // 3 轮 × (user+assistant)
    }

    @Test
    fun `按 token 预算裁剪而不是字符数`() {
        // 每个字符算 10 token，模拟"字符少但 token 多"的场景
        val heavy = ChatHistory(countTokens = { it.length * 10 }, keepRecentTurns = 1)
        repeat(4) { i ->
            val t = heavy.startTurn("Q$i")
            heavy.complete(t, "A$i")
        }
        // 每轮 ( "Q3".length*10 + 4 ) * 2 = 48 token；
        // 预算 100 装不下 2 轮（96 可以，但这里故意压到 60，只留最近 1 轮）
        val msgs = heavy.messagesForRequest(budgetTokens = 60)
        // 只保留最近 1 轮
        assertEquals(2, msgs.size)
        assertEquals("Q3", msgs[0].second)
        assertEquals("A3", msgs[1].second)
    }

    @Test
    fun `每轮的开销计入预算`() {
        val h = ChatHistory(countTokens = { 0 }, keepRecentTurns = 1, perMessageOverhead = 5)
        repeat(3) { i ->
            val t = h.startTurn("")
            h.complete(t, "")
        }
        // 3 轮 × 2 条 × 5 token = 30
        assertEquals(30, h.usedTokens())
    }

    @Test
    fun `未完成的轮次也能被裁剪`() {
        val h = history(keep = 1)
        repeat(5) { i -> h.startTurn("Q$i") }   // 都没 complete
        val msgs = h.messagesForRequest(budgetTokens = 1)
        assertEquals(1, msgs.size)
        assertEquals("Q4", msgs[0].second)
    }

    @Test
    fun `abort 可以撤销失败的一轮`() {
        val h = history()
        val t = h.startTurn("会失败的问题")
        assertEquals(1, h.size())
        h.abort(t)
        assertEquals(0, h.size())
    }

    @Test
    fun `系统预设为空时不出现在消息里`() {
        val h = history()
        h.systemPrompt = "   "
        h.startTurn("Q")
        val msgs = h.messagesForRequest(1000)
        assertTrue(msgs.none { it.first == "system" })
    }
}
