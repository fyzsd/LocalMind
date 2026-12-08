package app.localmind

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private var modelUri: Uri? = null
    private lateinit var modelStatus: TextView
    private lateinit var transcript: TextView
    private lateinit var prompt: EditText

    private val pickModel = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 0)
            setBackgroundColor(0xFFF7F8FA.toInt())
        }

        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 28f
            setTextColor(0xFF172033.toInt())
        }
        page.addView(title)

        val subtitle = TextView(this).apply {
            text = getString(R.string.subtitle)
            textSize = 14f
            setPadding(0, dp(4), 0, dp(20))
            setTextColor(0xFF667085.toInt())
        }
        page.addView(subtitle)

        val choose = Button(this).apply {
            text = getString(R.string.choose_model)
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(intent, pickModel)
            }
        }
        page.addView(choose, matchWrap())

        modelStatus = TextView(this).apply {
            text = getString(R.string.model_none)
            textSize = 13f
            setPadding(0, dp(12), 0, dp(18))
            setTextColor(0xFF475467.toInt())
        }
        page.addView(modelStatus)

        val divider = TextView(this).apply {
            text = getString(R.string.section_chat)
            textSize = 18f
            setTextColor(0xFF172033.toInt())
            setPadding(0, dp(8), 0, dp(8))
        }
        page.addView(divider)

        val scroll = ScrollView(this)
        transcript = TextView(this).apply {
            text = getString(R.string.welcome)
            textSize = 15f
            setTextColor(0xFF344054.toInt())
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        scroll.addView(transcript)
        page.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        prompt = EditText(this).apply {
            hint = getString(R.string.prompt_hint)
            textSize = 15f
        }
        page.addView(prompt, matchWrap())

        val send = Button(this).apply {
            text = getString(R.string.send)
            setOnClickListener {
                val message = prompt.text.toString().trim()
                if (message.isNotEmpty()) {
                    val prefix = getString(
                        if (modelUri == null) R.string.need_model_first else R.string.engine_not_ready
                    )
                    transcript.append(
                        "\n\n" + getString(R.string.transcript_turn, message, prefix)
                    )
                    prompt.text.clear()
                }
            }
        }
        page.addView(send, matchWrap())

        val footer = TextView(this).apply {
            text = getString(R.string.footer)
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(0xFF667085.toInt())
            setPadding(0, dp(18), 0, 0)
        }
        page.addView(footer)

        setContentView(page)
        applyInsets(page)
    }

    /**
     * Android 15+ 默认 edge-to-edge，内容会顶到状态栏/导航栏下面。
     * 这里按系统栏与刘海安全区补内边距，保证页面不被遮挡。
     */
    private fun applyInsets(root: LinearLayout) {
        val baseLeft = dp(20)
        val baseTop = dp(20)
        val baseRight = dp(20)
        val baseBottom = dp(12)
        root.setPadding(baseLeft, baseTop, baseRight, baseBottom)

        root.setOnApplyWindowInsetsListener { view, insets ->
            val left: Int
            val top: Int
            val right: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                left = bars.left
                top = bars.top
                right = bars.right
                bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            view.setPadding(
                baseLeft + left,
                baseTop + top,
                baseRight + right,
                baseBottom + bottom
            )
            insets
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickModel && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            modelUri = uri
            try {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // 部分文档提供方不授予持久化权限，不影响本次会话使用
            }
            modelStatus.text = getString(R.string.model_selected, uri.toString())
            transcript.append("\n\n" + getString(R.string.model_uri_acquired))
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
}
