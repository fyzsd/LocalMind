package app.localmind

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream

class MainActivity : Activity() {

    private lateinit var modelStatus: TextView
    private lateinit var transcript: TextView
    private lateinit var prompt: EditText
    private lateinit var sendButton: Button
    private lateinit var chooseButton: Button
    private lateinit var scroll: ScrollView

    private var handle = 0L
    private var modelReady = false
    private var generating = false
    private var keepPfd: ParcelFileDescriptor? = null

    private lateinit var config: LlamaConfig

    private val main = Handler(Looper.getMainLooper())
    private val pickModel = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = LlamaConfig.load(this)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF7F8FA.toInt())
        }

        page.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 28f
            setTextColor(0xFF172033.toInt())
        })

        page.addView(TextView(this).apply {
            text = getString(R.string.subtitle)
            textSize = 14f
            setPadding(0, dp(4), 0, dp(16))
            setTextColor(0xFF667085.toInt())
        })

        chooseButton = Button(this).apply {
            text = getString(R.string.choose_model)
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(intent, pickModel)
            }
        }
        page.addView(chooseButton, matchWrap())

        modelStatus = TextView(this).apply {
            text = getString(R.string.model_none)
            textSize = 13f
            setPadding(0, dp(10), 0, dp(14))
            setTextColor(0xFF475467.toInt())
        }
        page.addView(modelStatus)

        page.addView(TextView(this).apply {
            text = getString(R.string.section_chat)
            textSize = 18f
            setTextColor(0xFF172033.toInt())
            setPadding(0, dp(6), 0, dp(8))
        })

        scroll = ScrollView(this)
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

        sendButton = Button(this).apply {
            text = getString(R.string.send)
            isEnabled = false
            setOnClickListener { onSendClicked() }
        }
        page.addView(sendButton, matchWrap())

        page.addView(TextView(this).apply {
            text = getString(R.string.footer)
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(0xFF667085.toInt())
            setPadding(0, dp(14), 0, 0)
        })

        setContentView(page)
        applyInsets(page)
    }

    override fun onDestroy() {
        if (handle != 0L) {
            LlamaBridge.nativeCancel(handle)
            LlamaBridge.nativeFree(handle)
            handle = 0L
        }
        keepPfd?.close()
        keepPfd = null
        super.onDestroy()
    }

    // ---------------- 模型加载 ----------------

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pickModel || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // 部分文档提供方不授予持久化权限，不影响本次使用
        }
        loadModel(uri)
    }

    private fun loadModel(uri: Uri) {
        setBusy(true, getString(R.string.status_loading))
        appendTranscript("\n\n" + getString(R.string.log_select, uri.toString()))

        Thread {
            var result: String? = null
            try {
                // 先尝试零拷贝：把 SAF 的 fd 直接交给 llama.cpp 做 mmap
                val pfd = contentResolver.openFileDescriptor(uri, "r")
                keepPfd?.close()
                keepPfd = pfd
                if (pfd != null) {
                    result = tryLoad("/proc/self/fd/${pfd.fd}")
                }
                if (result == null) {
                    // 退化为复制到私有目录（云盘 / 管道型 provider）
                    keepPfd?.close()
                    keepPfd = null
                    main.post { appendTranscript("\n" + getString(R.string.log_copying)) }
                    val copied = copyToPrivate(uri)
                    result = tryLoad(copied.absolutePath)
                }
            } catch (t: Throwable) {
                result = null
                main.post { appendTranscript("\n" + getString(R.string.err_fmt, t.message ?: t.toString())) }
            }

            val loaded = result
            main.post {
                if (loaded == null) {
                    modelReady = false
                    modelStatus.text = getString(R.string.status_failed)
                    setBusy(false, null)
                } else {
                    modelReady = true
                    modelStatus.text = getString(R.string.status_ready, loaded, config.source)
                    appendTranscript("\n" + getString(R.string.log_ready, loaded))
                    setBusy(false, null)
                }
            }
        }.start()
    }

    /** 返回模型信息字符串；失败返回 null。 */
    private fun tryLoad(path: String): String? {
        val h = LlamaBridge.nativeLoadModel(path, config.nCtx, resolveThreads())
        if (h == 0L) return null
        synchronized(this) {
            if (handle != 0L) LlamaBridge.nativeFree(handle)
            handle = h
        }
        return LlamaBridge.nativeModelInfo(h)
    }

    private fun copyToPrivate(uri: Uri): File {
        val dir = File(filesDir, "models").apply { mkdirs() }
        val out = File(dir, "model.gguf")
        contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "无法打开模型文件" }
            FileOutputStream(out).use { output -> input.copyTo(output, 1 shl 20) }
        }
        return out
    }

    // ---------------- 生成 ----------------

    private fun onSendClicked() {
        if (generating) {
            LlamaBridge.nativeCancel(handle)
            return
        }
        val text = prompt.text.toString().trim()
        if (text.isEmpty()) return
        if (!modelReady || handle == 0L) {
            appendTranscript("\n\n" + getString(R.string.need_model_first))
            return
        }

        prompt.setText("")
        appendTranscript(getString(R.string.chat_you, text))

        generating = true
        sendButton.text = getString(R.string.stop)

        Thread {
            val filter = ThinkFilter()
            var tokens = 0
            val started = SystemClock.elapsedRealtime()
            try {
                LlamaBridge.nativeGenerate(
                    handle, text, config.maxTokens, config.topK, config.topP, config.temperature,
                    LlamaBridge.TokenSink { piece ->
                    tokens++
                    val visible = filter.feed(piece)
                    if (visible.isNotEmpty()) {
                        main.post { appendTranscriptInline(visible) }
                    }
                })
                val tail = filter.finish()
                if (tail.isNotEmpty()) main.post { appendTranscriptInline(tail) }
            } catch (t: Throwable) {
                main.post { appendTranscript("\n" + getString(R.string.err_fmt, t.message ?: t.toString())) }
            }

            val seconds = (SystemClock.elapsedRealtime() - started) / 1000.0
            val tps = if (seconds > 0) tokens / seconds else 0.0
            main.post {
                if (filter.reasoning.isEmpty() && tokens > 0) {
                    // 没说人话，只吐了思考 —— 明确告知，而不是显示空白
                    appendTranscript("\n" + getString(R.string.cot_hidden_only))
                }
                appendTranscript(getString(R.string.stats_done, tokens, tps))
                generating = false
                sendButton.text = getString(R.string.send)
                sendButton.isEnabled = modelReady
            }
        }.start()
    }

    // ---------------- 界面小工具 ----------------

    private fun setBusy(busy: Boolean, status: String?) {
        chooseButton.isEnabled = !busy
        prompt.isEnabled = !busy
        sendButton.isEnabled = !busy && modelReady
        busy.let { }
        if (status != null) modelStatus.text = status
    }

    private fun appendTranscript(text: String) {
        transcript.append(text)
        scrollToBottom()
    }

    private fun appendTranscriptInline(text: String) {
        transcript.append(text)
        scrollToBottom()
    }

    private fun scrollToBottom() {
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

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
                baseLeft + left, baseTop + top, baseRight + right, baseBottom + bottom
            )
            insets
        }
    }

    private fun resolveThreads(): Int {
        if (config.threads > 0) return config.threads
        val cores = Runtime.getRuntime().availableProcessors()
        return cores.coerceIn(2, 6)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )


}
