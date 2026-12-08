package app.localmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkFilterTest {

    // 用转义构造标签，避免源码里的尖括号被任何工具链误处理
    private val O = "\u003Cthink\u003E"
    private val C = "\u003C/think\u003E"

    private fun feedAll(chunks: List<String>): String {
        val f = ThinkFilter()
        val sb = StringBuilder()
        for (c in chunks) sb.append(f.feed(c))
        sb.append(f.finish())
        return sb.toString()
    }

    @Test
    fun `no_tag_passthrough`() {
        val out = feedAll(listOf("你好，", "我是 LocalMind。"))
        assertEquals("你好，我是 LocalMind。", out)
    }

    @Test
    fun `whole_think_block_dropped`() {
        val out = feedAll(listOf("${O}用户问好，应该礼貌回应。${C}你好！有什么可以帮你？"))
        assertEquals("你好！有什么可以帮你？", out)
    }

    @Test
    fun `tags_split_char_by_char_do_not_leak`() {
        val raw = "${O}先想一想。${C}答案是 42。"
        val out = feedAll(raw.map { it.toString() })
        assertEquals("答案是 42。", out)
    }

    @Test
    fun `only_thinking_gives_empty_output`() {
        val f = ThinkFilter()
        val out = StringBuilder()
        out.append(f.feed("${O}只有思考"))
        out.append(f.feed("，没有回答"))
        out.append(f.finish())
        assertEquals("", out.toString())
        assertTrue(f.reasoning.contains("只有思考"))
    }

    @Test
    fun `trailing_partial_tag_is_flushed_not_swallowed`() {
        val f = ThinkFilter()
        val a = f.feed("正常文本 " + O.substring(0, 4))
        assertEquals("正常文本 ", a)
        val b = f.finish()
        assertEquals(O.substring(0, 4), b)
    }

    @Test
    fun `reasoning_text_never_reaches_visible_output`() {
        val f = ThinkFilter()
        var visible = ""
        for (c in "${O}思考密钥abc${C}结果".map { it.toString() }) {
            visible += f.feed(c)
        }
        visible += f.finish()
        assertFalse(visible.contains("密钥"))
        assertTrue(f.reasoning.toString().contains("密钥"))
        assertEquals("结果", visible)
    }
}
