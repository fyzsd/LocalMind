package app.localmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LlamaConfigTest {

    @Test
    fun `只填 key 时回落到默认接口与模型`() {
        val (url, model) = LlamaConfig.normalizedOnline("", "")
        assertEquals(LlamaConfig.DEFAULT_ONLINE_BASE_URL, url)
        assertEquals(LlamaConfig.DEFAULT_ONLINE_MODEL, model)
        // 这样的配置必须被判定为「可用」，否则又会出现「填了 key 却提示未配置」
        assertTrue(LlamaConfig.DEFAULT.copy(onlineBaseUrl = url, onlineModel = model).onlineConfigured)
    }

    @Test
    fun `自定义接口与模型不被覆盖`() {
        val (url, model) = LlamaConfig.normalizedOnline("https://api.example.com/v1", "my-model")
        assertEquals("https://api.example.com/v1", url)
        assertEquals("my-model", model)
    }

    @Test
    fun `漏写协议头自动补 https`() {
        assertEquals(
            "https://api.deepseek.com/v1",
            LlamaConfig.normalizeBaseUrl("api.deepseek.com/v1"),
        )
    }

    @Test
    fun `末尾斜杠与首尾空白被清理`() {
        assertEquals(
            "https://api.deepseek.com/v1",
            LlamaConfig.normalizeBaseUrl("  https://api.deepseek.com/v1/  "),
        )
    }

    @Test
    fun `默认预设是 DeepSeek 且 id 不重复`() {
        val presets = LlamaConfig.DEFAULT.onlinePresets
        assertTrue(presets.size >= 2)
        assertEquals(LlamaConfig.DEFAULT_ONLINE_PRESET_ID, presets.first().id)
        assertEquals("DeepSeek", presets.first().name)
        assertEquals(LlamaConfig.DEFAULT_ONLINE_BASE_URL, presets.first().baseUrl)
        assertEquals(presets.size, presets.map { it.id }.distinct().size)
        assertTrue(presets.all { it.baseUrl.startsWith("https://") && it.model.isNotBlank() })
    }

    @Test
    fun `空接口地址不算已配置`() {
        val cfg = LlamaConfig.DEFAULT.copy(onlineBaseUrl = "", onlineModel = "deepseek-chat")
        assertTrue(!cfg.onlineConfigured)
    }
}
