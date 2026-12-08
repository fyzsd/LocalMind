package app.localmind

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import android.widget.Toast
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
    private var configPath: String = ""
    private var onlineMode = false
    private val cancelOnline = java.util.concurrent.atomic.AtomicBoolean(false)
    private lateinit var onlineSwitch: android.widget.Switch

    private val main = Handler(Looper.getMainLooper())
    private val pickModel = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = LlamaConfig.load(this)
        configPath = LlamaConfig.externalPath(this)?.absolutePath ?: "（不可用）"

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

        onlineSwitch = android.widget.Switch(this).apply {
            setText(
                if (config.onlineConfigured) R.string.online_switch_label
                else R.string.online_switch_unconfigured
            )
            textSize = 14f
            setPadding(0, dp(6), 0, dp(6))
            // 没配置就只能本地，开关置灰，避免用户点了没反应还刷屏
            isEnabled = config.onlineConfigured
            setOnCheckedChangeListener { _, checked ->
                onlineMode = checked
                Toast.makeText(
                    this@MainActivity,
                    if (checked) R.string.mode_switched_online else R.string.mode_switched_local,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        page.addView(onlineSwitch, matchWrap())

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

        page.addView(Button(this).apply {
            text = getString(R.string.settings_button)
            setOnClickListener { showSettingsDialog() }
        }, matchWrap())

        page.addView(Button(this).apply {
            text = getString(R.string.view_log)
            setOnClickListener { showLogDialog() }
        }, matchWrap())

        page.addView(TextView(this).apply {
            text = getString(R.string.footer)
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(0xFF667085.toInt())
            setPadding(0, dp(14), 0, 0)
        })

        setContentView(page)
        applyInsets(page)

        onlineMode = config.onlineEnabled && config.onlineConfigured
        if (onlineMode) onlineSwitch.isChecked = true

        // 内置模型优先：装完直接可用，不需要用户再挑文件
        maybeAutoLoadBundled()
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

    // ---------------- 内置模型 ----------------

    private fun maybeAutoLoadBundled() {
        // 没有内置模型时（APK 不含 gguf），静默跳过，等用户自己选文件
        if (!hasBundledModel()) {
            modelStatus.text = getString(R.string.model_none)
            return
        }
        Thread {
            val target = File(File(filesDir, "models"), BUNDLED_MODEL)
            try {
                if (!target.isFile || target.length() < 1024L * 1024L) {
                    main.post {
                        setBusy(true, getString(R.string.status_unpacking))
                    }
                    unpackBundled(target)
                }
                val info = tryLoad(target.absolutePath)
                main.post {
                    if (info != null) {
                        modelReady = true
                        modelStatus.text = getString(R.string.status_ready, info, config.source)
                        appendTranscript("\n\n" + getString(R.string.log_bundled, info))
                        setBusy(false, null)
                    } else {
                        modelStatus.text = getString(R.string.status_failed)
                        appendTranscript("\n\n" + getString(R.string.log_on_failure) + "\n" + logTail())
                        setBusy(false, null)
                    }
                }
            } catch (t: Throwable) {
                main.post {
                    modelStatus.text = getString(R.string.status_failed)
                    appendTranscript("\n\n" + getString(R.string.err_fmt, t.message ?: t.toString()))
                    setBusy(false, null)
                }
            }
        }.start()
    }

    /**
     * 把内置模型解包到私有目录。
     *
     * 单个 gguf 超过 4 GB 时（ZIP64）打包/安装都可能出问题，所以同时支持分片存放：
     * assets/models/default.gguf.part1 / .part2 ...，这里按名字顺序拼接。
     */
    private fun hasBundledModel(): Boolean {
        val list = assets.list("models") ?: return false
        return list.any { it == BUNDLED_MODEL || it.startsWith(BUNDLED_MODEL + ".part") }
    }

    private fun unpackBundled(target: File) {
        val dir = "models"
        val parts = (assets.list(dir) ?: emptyArray())
            .filter { it.startsWith(BUNDLED_MODEL + ".part") }
            .sorted()
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, BUNDLED_MODEL + ".tmp")
        FileOutputStream(tmp).use { out ->
            if (parts.isNotEmpty()) {
                for (p in parts) {
                    assets.open("$dir/$p").use { it.copyTo(out, 1 shl 20) }
                }
            } else {
                assets.open("$dir/$BUNDLED_MODEL").use { it.copyTo(out, 1 shl 20) }
            }
        }
        // 原子替换，避免中途被杀留下半个模型文件
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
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
                    appendTranscript("\n\n" + getString(R.string.log_on_failure))
                    appendTranscript(logTail())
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
        cancelOnline.set(true)

        val text = prompt.text.toString().trim()
        if (text.isEmpty()) return
        if (onlineMode) {
            if (!config.onlineConfigured) {
                appendTranscript("\n\n" + getString(R.string.online_not_configured))
                return
            }
        } else if (!modelReady || handle == 0L) {
            appendTranscript("\n\n" + getString(R.string.need_model_first))
            return
        }

        prompt.setText("")
        appendTranscript(getString(R.string.chat_you, text))

        generating = true
        sendButton.text = getString(R.string.stop)
        cancelOnline.set(false)

        Thread {
            val filter = ThinkFilter()
            var tokens = 0
            val started = SystemClock.elapsedRealtime()
            try {
                if (onlineMode) {
                    OnlineClient.stream(config, text, cancelOnline) { piece ->
                        tokens += emit(filter, piece)
                    }
                } else {
                    LlamaBridge.nativeGenerate(
                        handle, text, config.maxTokens, config.topK, config.topP, config.temperature,
                        LlamaBridge.TokenSink { piece -> tokens += emit(filter, piece) }
                    )
                }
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

    /** 把一段增量文本过 CoT 过滤器后送到界面，返回 token 计数增量。 */
    private fun emit(filter: ThinkFilter, piece: String): Int {
        val visible = filter.feed(piece)
        if (visible.isNotEmpty()) main.post { appendTranscriptInline(visible) }
        return 1
    }

    // ---------------- 在线接口设置 ----------------

    private fun showSettingsDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }

        fun field(label: String, value: String, hintText: String, password: Boolean = false): EditText {
            box.addView(TextView(this).apply {
                text = label
                textSize = 12f
                setPadding(0, dp(10), 0, dp(2))
                setTextColor(0xFF475467.toInt())
            })
            val e = EditText(this).apply {
                setText(value)
                hint = hintText
                textSize = 13f
                if (password) {
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
            }
            box.addView(e)
            return e
        }

        val baseUrl = field(getString(R.string.cfg_base_url), config.onlineBaseUrl, "https://api.deepseek.com/v1")
        val model = field(getString(R.string.cfg_model), config.onlineModel, "deepseek-chat")
        val key = field(getString(R.string.cfg_api_key), config.onlineApiKey, "sk-...", password = true)

        AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ ->
                val updated = config.copy(
                    onlineBaseUrl = baseUrl.text.toString().trim(),
                    onlineModel = model.text.toString().trim(),
                    onlineApiKey = key.text.toString().trim(),
                    onlineEnabled = true,
                )
                val ok = LlamaConfig.save(this, updated)
                config = LlamaConfig.load(this)
                refreshOnlineSwitch()
                Toast.makeText(
                    this,
                    if (ok) R.string.settings_saved else R.string.settings_save_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    /** 配置变化后刷新开关状态（不触发 Toast） */
    private fun refreshOnlineSwitch() {
        onlineSwitch.setOnCheckedChangeListener(null)
        val configured = config.onlineConfigured
        onlineSwitch.isEnabled = configured
        onlineSwitch.setText(
            if (configured) R.string.online_switch_label else R.string.online_switch_unconfigured
        )
        onlineMode = configured && config.onlineEnabled
        onlineSwitch.isChecked = onlineMode
        onlineSwitch.setOnCheckedChangeListener { _, checked ->
            onlineMode = checked
            Toast.makeText(
                this,
                if (checked) R.string.mode_switched_online else R.string.mode_switched_local,
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // ---------------- 日志 ----------------

    private fun showLogDialog() {
        val nativeLog = LlamaBridge.nativeDumpLog().ifEmpty { getString(R.string.log_empty) }
        val text = getString(R.string.config_path_line, configPath) + "\n\n" + nativeLog
        val body = TextView(this).apply {
            this.text = text
            textSize = 11f
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val scroll = ScrollView(this).apply { addView(body) }
        AlertDialog.Builder(this)
            .setTitle(R.string.log_title)
            .setView(scroll)
            .setPositiveButton(R.string.log_copy) { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("LocalMind log", text))
                Toast.makeText(this, R.string.log_copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    // ---------------- 界面小工具 ----------------

    private fun logTail(maxLines: Int = 12): String {
        val lines = LlamaBridge.nativeDumpLog().trim().lines()
        return lines.takeLast(maxLines).joinToString("\n")
    }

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

    private companion object {
        const val BUNDLED_MODEL = "default.gguf"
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
