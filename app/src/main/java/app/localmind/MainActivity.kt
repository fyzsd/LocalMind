package app.localmind

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.DocumentsContract
import android.text.Html
import android.text.TextUtils
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.localmind.databinding.ActivityMainBinding
import app.localmind.databinding.DialogLocalModelsBinding
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var adapter: ChatAdapter
    private val messages = mutableListOf<Message>()

    private lateinit var config: LlamaConfig
    private var configPath: String = ""

    private var handle = 0L
    private var modelReady = false
    private var generating = false
    private var onlineMode = false
    private var localModelName = ""
    private var nextId = 1L

    /** 是否显示思考过程（CoT），默认关闭，存在 SharedPreferences。 */
    @Volatile
    private var showCot = false

    /** 用户是否停在底部：往上翻历史后不再强制吸底。 */
    private var autoFollow = true
    private var scrollPosted = false

    private val scrollRunnable = Runnable {
        scrollPosted = false
        if (!autoFollow || messages.isEmpty()) return@Runnable
        b.messages.scrollToPosition(messages.size - 1)
    }

    private val prefCot = "pref_show_cot"

    /** 多轮上下文：token 阈值滑动窗口，保留系统预设 + 最近 3 轮 */
    private lateinit var convo: ChatHistory
    private var currentTurn: ChatHistory.Turn? = null
    private var downloading = false
    private var attachment: Attachment? = null
    private var pendingPicker: Pending = Pending.NONE
    private var keepPfd: ParcelFileDescriptor? = null

    private val cancelOnline = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())

    private enum class Pending { NONE, MODEL, FILE }

    private data class Attachment(val name: String, val content: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        config = LlamaConfig.load(this)
        convo = ChatHistory(countTokens = ::countTokens, keepRecentTurns = 3).apply {
            systemPrompt = config.systemPrompt
        }
        configPath = LlamaConfig.externalPath(this)?.absolutePath ?: "（不可用）"
        onlineMode = config.onlineEnabled && config.onlineConfigured
        showCot = getSharedPreferences("localmind", MODE_PRIVATE).getBoolean(prefCot, false)

        setupUi()
    }

    // ---------------- 界面装配 ----------------

    private fun setupUi() {
        adapter = ChatAdapter(messages).apply {
            setHasStableIds(true)
            showCot = this@MainActivity.showCot
        }
        b.toolbar.menu.findItem(R.id.action_show_cot)?.isChecked = showCot
        b.messages.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        b.messages.adapter = adapter
        // 流式输出时禁用默认的变更动画，否则每个 token 都会闪一下
        b.messages.itemAnimator = null
        b.messages.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    // 从底部开始拖动时保持跟随，往上滑后由 onScrolled 关掉
                    autoFollow = !rv.canScrollVertically(1)
                }
            }

            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                // 用户手指拖动或惯性滑动时，按是否到底决定要不要继续吸底
                if (rv.scrollState == RecyclerView.SCROLL_STATE_DRAGGING ||
                    rv.scrollState == RecyclerView.SCROLL_STATE_SETTLING
                ) {
                    autoFollow = !rv.canScrollVertically(1)
                }
            }
        })

        b.toolbar.subtitle = if (onlineMode) {
            getString(R.string.mode_online, config.onlineModel)
        } else {
            getString(R.string.status_idle_short)
        }

        b.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_show_cot -> { toggleShowCot(); true }
                R.id.action_models -> { showModelLibrary(); true }
                R.id.action_model_dir -> { showLocalModelsDialog(); true }
                R.id.action_model -> { pickModel(); true }
                R.id.action_online -> { toggleOnline(); true }
                R.id.action_online_settings -> { showSettingsDialog(); true }
                R.id.action_prompt -> { showPromptDialog(); true }
                R.id.action_params -> { showGenerationDialog(); true }
                R.id.action_log -> { showLogDialog(); true }
                R.id.action_clear -> { clearChat(); true }
                else -> false
            }
        }

        b.send.setOnClickListener { onSendClicked() }
        b.attach.setOnClickListener { pickFile() }

        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            // 键盘弹出时输入栏要跟着上移，否则会被遮住
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = maxOf(bars.bottom, ime.bottom)
            // 只在值变化时重设 padding，避免每帧都触发一次整页重排
            if (v.paddingLeft != bars.left || v.paddingTop != bars.top ||
                v.paddingRight != bars.right || v.paddingBottom != bottom
            ) {
                v.setPadding(bars.left, bars.top, bars.right, bottom)
            }
            insets
        }

        addSystem(getString(R.string.welcome_msg))
    }

    // ---------------- 消息列表 ----------------

    private fun addMessage(role: Message.Role, text: String): Int {
        messages.add(Message(nextId++, role, text))
        adapter.notifyItemInserted(messages.size - 1)
        scrollToBottom()
        return messages.size - 1
    }

    private fun addSystem(text: String): Int = addMessage(Message.Role.SYSTEM, text)

    /**
     * 吸底：同一帧内的多次请求合并成一次，用瞬移代替 smoothScroll，
     * 避免平滑滚动和流式内容增长互相抢位置导致上下抖。
     */
    private fun scrollToBottom(force: Boolean = false) {
        if (force) autoFollow = true
        if (!autoFollow || scrollPosted) return
        scrollPosted = true
        if (!b.messages.post(scrollRunnable)) scrollPosted = false
    }

    private fun clearChat() {
        convo.clear()
        currentTurn = null
        autoFollow = true
        val removed = messages.size
        messages.clear()
        if (removed > 0) adapter.notifyItemRangeRemoved(0, removed)
        addSystem(getString(R.string.welcome_msg))
    }

    // ---------------- 模型库 ----------------

    /** 右上角菜单里的「显示思考过程」开关，状态持久化。 */
    private fun toggleShowCot() {
        showCot = !showCot
        getSharedPreferences("localmind", MODE_PRIVATE)
            .edit().putBoolean(prefCot, showCot).apply()
        b.toolbar.menu.findItem(R.id.action_show_cot)?.isChecked = showCot
        adapter.showCot = showCot
        // 正在生成的那条默认展开，历史消息保持折叠
        if (showCot) {
            messages.firstOrNull { it.role == Message.Role.ASSISTANT && it.streaming }
                ?.cotExpanded = true
        }
        adapter.notifyDataSetChanged()
        Toast.makeText(
            this,
            if (showCot) R.string.cot_shown else R.string.cot_hidden,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showModelLibrary() {
        val presets = ModelPreset.loadAll(this)
        if (presets.isEmpty()) {
            addSystem(getString(R.string.model_download_failed, "内置模型列表为空"))
            return
        }
        val downloader = ModelDownloader(this)
        val hintColor = String.format("#%06X", 0xFFFFFF and getColor(R.color.text_secondary))
        val noteColor = String.format("#%06X", 0xFFFFFF and getColor(R.color.text_tertiary))
        val labels = presets.map { p ->
            val f = downloader.targetFile(p)
            val state = if (f.isFile && f.length() > (1L shl 20)) {
                getString(R.string.model_already)
            } else {
                getString(R.string.model_not_downloaded)
            }
            // 名称下方：内存提示一行浅灰小字，再下面一行更淡的说明
            val html = buildString {
                append("<b>").append(TextUtils.htmlEncode(p.name)).append("</b>")
                if (p.memory.isNotBlank()) {
                    append("<br><small><font color=\"").append(hintColor).append("\">")
                    append(TextUtils.htmlEncode(p.memory)).append("</font></small>")
                }
                append("<br><small><font color=\"").append(noteColor).append("\">")
                append(TextUtils.htmlEncode("${p.note} · $state")).append("</font></small>")
            }
            Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY) as CharSequence
        }.toTypedArray()

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.model_library_title)
            .setItems(labels) { _, which ->
                val p = presets[which]
                val f = downloader.targetFile(p)
                if (f.isFile && f.length() > (1L shl 20)) {
                    loadFromPath(f)
                } else {
                    confirmDownload(p)
                }
            }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    /** 模型存储目录：授权一次后自动扫描，点击列表项直接加载。 */
    private fun showLocalModelsDialog() {
        val tree = ModelDirectory.savedTree(this)
        val view = DialogLocalModelsBinding.inflate(layoutInflater)
        val scanned = tree?.let { ModelDirectory.scan(this, it) }
        val models = scanned ?: emptyList()

        lateinit var dialog: androidx.appcompat.app.AlertDialog
        val adapter = LocalModelAdapter(models) { model ->
            dialog.dismiss()
            loadModel(model.uri)
        }
        view.list.layoutManager = LinearLayoutManager(this)
        view.list.adapter = adapter
        view.dirPath.text = if (tree == null) {
            getString(R.string.model_dir_unauthorized, ModelDirectory.displayPath(null))
        } else {
            ModelDirectory.displayPath(tree)
        }
        view.changeDir.setOnClickListener {
            dialog.dismiss()
            pickModelDir()
        }
        view.empty.isVisible = models.isEmpty()
        view.empty.text = when {
            tree == null -> getString(R.string.model_dir_not_granted)
            scanned == null -> getString(R.string.model_dir_unreadable)
            else -> getString(R.string.model_dir_empty)
        }

        dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.model_dir_title)
            .setView(view.root)
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    private fun pickModelDir() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, ModelDirectory.defaultPickerUri())
            },
            REQ_TREE
        )
    }

    private fun confirmDownload(preset: ModelPreset) {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.model_download_title)
            .setMessage(getString(R.string.model_download_msg, preset.name, preset.sizeMb))
            .setPositiveButton(R.string.model_download_ok) { _, _ -> startDownload(preset) }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    private fun startDownload(preset: ModelPreset) {
        if (downloading) {
            Toast.makeText(this, R.string.dl_busy, Toast.LENGTH_SHORT).show()
            return
        }
        downloading = true
        addSystem(getString(R.string.model_download_title) + ": " + preset.name)

        Thread {
            val downloader = ModelDownloader(this)
            try {
                val file = downloader.download(preset, { got, total ->
                    val pct = if (total > 0) (got * 100 / total).toInt() else 0
                    main.post {
                        b.toolbar.subtitle = getString(R.string.model_downloading, pct)
                    }
                })
                main.post {
                    b.toolbar.subtitle = getString(R.string.model_downloaded_loading)
                    loadFromPath(file)
                }
            } catch (t: Throwable) {
                main.post {
                    b.toolbar.subtitle = getString(R.string.status_idle_short)
                    addSystem(getString(R.string.model_download_failed, t.message ?: t.toString()))
                }
            } finally {
                downloading = false
            }
        }.start()
    }

    /** 从已下载文件加载（下载完成后直接用，避免再走一次文件选择） */
    private fun loadFromPath(file: File) {
        Thread {
            val info = tryLoad(file.absolutePath)
            main.post {
                if (info == null) {
                    modelReady = false
                    b.toolbar.subtitle = getString(R.string.status_idle_short)
                    addSystem(getString(R.string.model_load_failed))
                    addSystem(logTail())
                } else {
                    modelReady = true
                    b.toolbar.subtitle = info
                    addSystem(getString(R.string.log_ready, info))
                }
            }
        }.start()
    }

    // ---------------- 选文件 ----------------

    private fun pickModel() {
        pendingPicker = Pending.MODEL
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            },
            REQ_PICK
        )
    }

    private fun pickFile() {
        pendingPicker = Pending.FILE
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            },
            REQ_PICK
        )
    }

    @Deprecated("兼容旧 API，避免引入 androidx activity-result 依赖")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_TREE) {
            if (resultCode == RESULT_OK) {
                val uri = data?.data ?: return
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                ModelDirectory.saveTree(this, uri)
                Toast.makeText(this, R.string.model_dir_saved, Toast.LENGTH_SHORT).show()
                showLocalModelsDialog()
            }
            return
        }
        if (requestCode != REQ_PICK || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (pendingPicker) {
            Pending.MODEL -> loadModel(uri)
            Pending.FILE -> attachFile(uri)
            Pending.NONE -> Unit
        }
        pendingPicker = Pending.NONE
    }

    private fun attachFile(uri: Uri) {
        val name = queryName(uri)
        val text = runCatching { readTextLimited(uri, MAX_ATTACH_CHARS) }.getOrNull()
        if (text.isNullOrBlank()) {
            addSystem(getString(R.string.attach_unsupported))
            return
        }
        attachment = Attachment(name, text)
        addSystem(getString(R.string.attach_added, name, text.length))
    }

    private fun queryName(uri: Uri): String {
        val proj = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME)
        contentResolver.query(uri, proj, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.let { return it }
            }
        }
        return uri.lastPathSegment ?: "file"
    }

    private fun readTextLimited(uri: Uri, limit: Int): String {
        contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "无法读取文件" }
            val buffer = CharArray(limit)
            var total = 0
            input.bufferedReader().use { reader ->
                while (total < limit) {
                    val n = reader.read(buffer, total, limit - total)
                    if (n <= 0) break
                    total += n
                }
            }
            return String(buffer, 0, total)
        }
    }

    // ---------------- 模型加载 ----------------

    private fun loadModel(uri: Uri) {
        localModelName = displayNameOf(uri)
        b.toolbar.subtitle = getString(R.string.status_loading)
        addSystem(getString(R.string.log_select, uri.toString()))

        Thread {
            var info: String? = null
            try {
                val pfd = contentResolver.openFileDescriptor(uri, "r")
                keepPfd?.close()
                keepPfd = pfd
                if (pfd != null) info = tryLoad("/proc/self/fd/${pfd.fd}")
                if (info == null) {
                    keepPfd?.close()
                    keepPfd = null
                    main.post { addSystem(getString(R.string.log_copying)) }
                    info = tryLoad(copyToPrivate(uri).absolutePath)
                }
            } catch (t: Throwable) {
                main.post { addSystem(getString(R.string.err_fmt, t.message ?: t.toString())) }
            }

            val loaded = info
            main.post {
                if (loaded == null) {
                    modelReady = false
                    b.toolbar.subtitle = getString(R.string.status_idle_short)
                    addSystem(getString(R.string.status_failed))
                    addSystem(logTail())
                } else {
                    modelReady = true
                    b.toolbar.subtitle = loaded
                    addSystem(getString(R.string.log_ready, loaded))
                }
            }
        }.start()
    }

    /** 取用户能看懂的文件名，用于回复里的「本地」来源标注。 */
    private fun displayNameOf(uri: Uri): String {
        val fromProvider = runCatching {
            contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null, null, null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        return fromProvider?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }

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
            FileOutputStream(out).use { o -> input.copyTo(o, 1 shl 20) }
        }
        return out
    }

    // ---------------- 发送 ----------------

    private fun onSendClicked() {
        if (generating) {
            cancelOnline.set(true)
            LlamaBridge.nativeCancel(handle)
            return
        }

        val text = b.input.text.toString().trim()
        if (text.isEmpty()) return

        // 这一轮用哪个通道，在发送瞬间定死；生成途中切模式不影响本轮
        val usedOnline = onlineMode

        if (usedOnline) {
            if (!config.onlineConfigured) {
                addSystem(getString(R.string.online_not_configured))
                return
            }
        } else if (!modelReady || handle == 0L) {
            addSystem(getString(R.string.need_model_first))
            return
        }

        val payload = buildString {
            attachment?.let {
                append(getString(R.string.attach_prefix, it.name))
                append('\n')
                append(it.content)
                append(getString(R.string.attach_suffix))
            }
            append(text)
        }

        // 多轮：按 token 阈值滑动窗口，保留系统预设与最近 3 轮
        currentTurn = convo.startTurn(payload)

        b.input.setText("")
        addMessage(Message.Role.USER, text)
        attachment = null

        val answerIndex = addMessage(Message.Role.ASSISTANT, "")
        messages[answerIndex].streaming = true
        messages[answerIndex].cotExpanded = showCot
        messages[answerIndex].source = if (usedOnline) {
            getString(R.string.source_online, config.onlineModel)
        } else {
            getString(R.string.source_local, localModelName.ifBlank { getString(R.string.source_local_default) })
        }
        adapter.notifyItemChanged(answerIndex)
        scrollToBottom(force = true) // 自己发消息时即使之前在看历史，也回到最新

        generating = true
        b.send.setImageResource(R.drawable.ic_stop)
        cancelOnline.set(false)

        Thread {
            val filter = ThinkFilter()
            var tokens = 0
            var lastReasoningLen = 0
            val started = SystemClock.elapsedRealtime()

            // 流式文本先攒在后台，最多每 50ms 往 UI 刷一次，减少重排次数
            val uiLock = Any()
            val pendingText = StringBuilder()
            val pendingReasoning = StringBuilder()
            var flushScheduled = false

            fun drainToUi() {
                val text: String
                val reasoning: String
                synchronized(uiLock) {
                    text = pendingText.toString()
                    pendingText.setLength(0)
                    reasoning = pendingReasoning.toString()
                    pendingReasoning.setLength(0)
                    flushScheduled = false
                }
                if (text.isEmpty() && reasoning.isEmpty()) return
                messages[answerIndex].text += text
                if (reasoning.isNotEmpty()) messages[answerIndex].reasoning = reasoning
                adapter.notifyItemChanged(answerIndex, ChatAdapter.PAYLOAD_STREAM)
                if (text.isNotEmpty()) scrollToBottom()
            }
            val flushRunnable = Runnable { drainToUi() }

            fun enqueue(text: String, reasoning: String?) {
                synchronized(uiLock) {
                    pendingText.append(text)
                    if (reasoning != null) {
                        pendingReasoning.setLength(0)
                        pendingReasoning.append(reasoning)
                    }
                    if (flushScheduled) return
                    flushScheduled = true
                }
                main.postDelayed(flushRunnable, 50)
            }

            fun onPiece(piece: String) {
                tokens++
                val visible = filter.feed(piece)
                // 只在开关打开且思考内容有增长时更新时间线，避免每个 token 都刷一遍
                val reasoning = if (showCot && filter.reasoning.length != lastReasoningLen) {
                    lastReasoningLen = filter.reasoning.length
                    filter.reasoning.toString()
                } else {
                    null
                }
                if (visible.isNotEmpty() || reasoning != null) enqueue(visible, reasoning)
            }

            try {
                val budget = (config.nCtx - config.maxTokens - 128).coerceAtLeast(256)
                val snapshot = convo.messagesForRequest(budget)
                if (usedOnline) {
                    OnlineClient.stream(config, snapshot, cancelOnline) { onPiece(it) }
                } else {
                    LlamaBridge.nativeGenerate(
                        handle,
                        snapshot.map { it.first }.toTypedArray(),
                        snapshot.map { it.second }.toTypedArray(),
                        config.maxTokens, config.topK, config.topP, config.temperature,
                        LlamaBridge.TokenSink { onPiece(it) }
                    )
                }
                val tail = filter.finish()
                // 生成结束把完整思考过程存下来：之后打开开关也能看到历史 CoT
                enqueue(tail, filter.reasoning.toString().ifEmpty { null })
            } catch (t: Throwable) {
                main.post { addSystem(getString(R.string.generate_failed, t.message ?: t.toString())) }
            }

            val seconds = (SystemClock.elapsedRealtime() - started) / 1000.0
            val tps = if (seconds > 0) tokens / seconds else 0.0

            main.removeCallbacks(flushRunnable)
            main.post {
                drainToUi() // 把最后一批还没刷出的 token 补上
                messages[answerIndex].streaming = false
                if (messages[answerIndex].text.isBlank()) {
                    messages[answerIndex].text = getString(R.string.empty_reply)
                }
                adapter.notifyItemChanged(answerIndex)
                val answer = messages[answerIndex].text
                val turn = currentTurn
                if (turn != null) {
                    if (answer.isNotBlank() && answer != getString(R.string.empty_reply)) {
                        convo.complete(turn, answer)
                    } else {
                        convo.abort(turn)
                    }
                    currentTurn = null
                }
                addSystem(getString(R.string.stats_msg, tokens, tps))
                generating = false
                b.send.setImageResource(R.drawable.ic_send)
            }
        }.start()
    }

    /**
     * token 计数：本地模型用真实分词器；在线/未加载时退化为估算
     * （CJK 每字 1 token，其余按 4 字符 1 token）。
     */
    private fun countTokens(text: String): Int {
        if (text.isEmpty()) return 0
        if (!onlineMode && handle != 0L) {
            val n = LlamaBridge.nativeCountTokens(handle, text)
            if (n > 0) return n
        }
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (ch.code in 0x2E80..0x9FFF || ch.code in 0xF900..0xFAFF || ch.code in 0xFF00..0xFFEF) {
                cjk++
            } else {
                other++
            }
        }
        return cjk + (other + 3) / 4
    }

    // ---------------- 在线 / 设置 ----------------

    private fun toggleOnline() {
        if (!config.onlineConfigured) {
            addSystem(getString(R.string.online_not_configured))
            return
        }
        onlineMode = !onlineMode
        b.toolbar.subtitle = if (onlineMode) {
            getString(R.string.mode_online, config.onlineModel)
        } else {
            getString(R.string.mode_local_short)
        }
        // 把切换写进对话，避免之后分不清哪条回复是谁答的
        addSystem(
            if (onlineMode) getString(R.string.switched_online, config.onlineModel)
            else getString(R.string.switched_local)
        )
        Toast.makeText(
            this,
            if (onlineMode) getString(R.string.online_on, config.onlineModel)
            else getString(R.string.online_off),
            Toast.LENGTH_SHORT
        ).show()
    }

    // ---------------- 系统预设 / 生成参数 ----------------

    private fun dialogLabel(t: String) = android.widget.TextView(this).apply {
        text = t
        textSize = 12f
        setPadding(0, dp(10), 0, dp(2))
        setTextColor(0xFF475467.toInt())
    }

    private fun dialogField(initial: String, hint: String, numeric: Boolean): EditText =
        EditText(this).apply {
            setText(initial)
            this.hint = hint
            textSize = 13f
            isSingleLine = true
            inputType = if (numeric) {
                android.text.InputType.TYPE_CLASS_NUMBER or
                    android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            } else {
                android.text.InputType.TYPE_CLASS_TEXT
            }
        }

    /** 系统预设可编辑：留空即恢复默认。 */
    private fun showPromptDialog() {
        val input = EditText(this).apply {
            setText(config.systemPrompt)
            textSize = 13f
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            minLines = 6
            maxLines = 12
            setPadding(dp(16), dp(12), dp(16), dp(12))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            hint = getString(R.string.prompt_hint)
        }

        fun applyPrompt(text: String) {
            val updated = config.copy(systemPrompt = text.trim())
            val ok = LlamaConfig.save(this, updated)
            config = LlamaConfig.load(this)
            convo.systemPrompt = config.systemPrompt
            addSystem(
                if (ok) getString(R.string.prompt_saved)
                else getString(R.string.settings_save_failed) + "：" + configPath
            )
        }

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.menu_prompt)
            .setView(android.widget.ScrollView(this).apply { addView(input) })
            .setPositiveButton(R.string.save) { _, _ -> applyPrompt(input.text.toString()) }
            .setNeutralButton(R.string.prompt_reset) { _, _ ->
                applyPrompt(LlamaConfig.DEFAULT_SYSTEM_PROMPT)
            }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    /** 生成参数可调：非法输入回落当前值，n_ctx 按 256 对齐。 */
    private fun showGenerationDialog() {
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }

        box.addView(dialogLabel(getString(R.string.params_ctx)))
        val nCtxField = dialogField(config.nCtx.toString(), "2048", true)
        box.addView(nCtxField)

        box.addView(dialogLabel(getString(R.string.params_max)))
        val maxField = dialogField(config.maxTokens.toString(), "512", true)
        box.addView(maxField)

        box.addView(dialogLabel(getString(R.string.params_threads)))
        val threadsField = dialogField(config.threads.toString(), "0", true)
        box.addView(threadsField)

        box.addView(dialogLabel(getString(R.string.params_topk)))
        val topKField = dialogField(config.topK.toString(), "40", true)
        box.addView(topKField)

        box.addView(dialogLabel(getString(R.string.params_topp)))
        val topPField = dialogField(config.topP.toString(), "0.95", true)
        box.addView(topPField)

        box.addView(dialogLabel(getString(R.string.params_temp)))
        val tempField = dialogField(config.temperature.toString(), "0.7", true)
        box.addView(tempField)

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.params_title)
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ ->
                val nCtxRaw = (nCtxField.text.toString().trim().toIntOrNull() ?: config.nCtx)
                    .coerceIn(512, 32768)
                val nCtx = (nCtxRaw / 256) * 256
                val maxTok = (maxField.text.toString().trim().toIntOrNull() ?: config.maxTokens)
                    .coerceIn(16, 8192)
                    .coerceAtMost(nCtx - 256)
                    .coerceAtLeast(16)
                val threads = (threadsField.text.toString().trim().toIntOrNull() ?: config.threads)
                    .coerceIn(0, 16)
                val topK = (topKField.text.toString().trim().toIntOrNull() ?: config.topK)
                    .coerceIn(1, 200)
                val topP = (topPField.text.toString().trim().toFloatOrNull() ?: config.topP)
                    .coerceIn(0.01f, 1f)
                val temp = (tempField.text.toString().trim().toFloatOrNull() ?: config.temperature)
                    .coerceIn(0f, 2f)

                val needsReload = nCtx != config.nCtx || threads != config.threads
                val updated = config.copy(
                    nCtx = nCtx,
                    maxTokens = maxTok,
                    threads = threads,
                    topK = topK,
                    topP = topP,
                    temperature = temp,
                )
                val ok = LlamaConfig.save(this, updated)
                config = LlamaConfig.load(this)
                if (ok) {
                    addSystem(getString(R.string.params_saved))
                    if (modelReady && needsReload) addSystem(getString(R.string.params_reload_hint))
                } else {
                    addSystem(getString(R.string.settings_save_failed) + "：" + configPath)
                }
            }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    private fun showSettingsDialog() {
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }

        fun label(t: String) = android.widget.TextView(this).apply {
            text = t
            textSize = 12f
            setPadding(0, dp(10), 0, dp(2))
            setTextColor(0xFF475467.toInt())
        }

        fun field(value: String, hint: String): EditText {
            val e = EditText(this).apply {
                setText(value)
                this.hint = hint
                textSize = 13f
                // 普通文本输入：不触发系统"安全键盘"，允许长按粘贴
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
                isSingleLine = true
            }
            box.addView(e)
            return e
        }

        // 空配置时直接把默认值填进输入框（placeholder 不是值，用户很容易只贴 key 就保存）
        val defaultOnline = LlamaConfig.normalizedOnline(config.onlineBaseUrl, config.onlineModel)
        val presets = config.onlinePresets.ifEmpty { LlamaConfig.DEFAULT_ONLINE_PRESETS }

        // 预设下拉：选中即填充地址和模型，之后仍然可以直接改输入框
        box.addView(label(getString(R.string.cfg_preset)))
        val presetNames = presets.map { it.name } + getString(R.string.preset_custom)
        val presetSpinner = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                presetNames,
            )
        }
        val matched = presets.indexOfFirst {
            it.baseUrl == defaultOnline.first && it.model == defaultOnline.second
        }
        presetSpinner.setSelection(if (matched >= 0) matched else presets.size, false)
        box.addView(presetSpinner)

        box.addView(label(getString(R.string.cfg_base_url)))
        val baseUrl = field(defaultOnline.first, LlamaConfig.DEFAULT_ONLINE_BASE_URL)
        box.addView(label(getString(R.string.cfg_model)))
        val model = field(defaultOnline.second, LlamaConfig.DEFAULT_ONLINE_MODEL)

        presetSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: android.view.View?,
                position: Int,
                id: Long,
            ) {
                // 只处理用户挑选预设；选「自定义」不动当前输入
                if (position in presets.indices) {
                    baseUrl.setText(presets[position].baseUrl)
                    model.setText(presets[position].model)
                }
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        box.addView(label(getString(R.string.cfg_api_key)))
        val key = field(config.onlineApiKey, "sk-...")
        // 一个「粘贴」按钮，省得在框里长按找粘贴菜单
        box.addView(android.widget.Button(this).apply {
            text = getString(R.string.paste_from_clipboard)
            textSize = 12f
            setOnClickListener {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = cm.primaryClip
                val text = if (clip != null && clip.itemCount > 0) {
                    clip.getItemAt(0).coerceToText(this@MainActivity).toString().trim()
                } else ""
                if (text.isEmpty()) {
                    Toast.makeText(this@MainActivity, R.string.clipboard_empty, Toast.LENGTH_SHORT).show()
                } else {
                    key.setText(text)
                    key.setSelection(text.length)
                }
            }
        })

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ ->
                val (url, modelName) = LlamaConfig.normalizedOnline(
                    baseUrl.text.toString(),
                    model.text.toString(),
                )
                val presetIdx = presetSpinner.selectedItemPosition
                val presetId = if (presetIdx in presets.indices) {
                    presets[presetIdx].id
                } else {
                    LlamaConfig.ONLINE_PRESET_CUSTOM
                }
                val updated = config.copy(
                    onlineBaseUrl = url,
                    onlineModel = modelName,
                    onlineApiKey = key.text.toString().trim(),
                    onlineEnabled = true,
                    onlinePresetId = presetId,
                    onlinePresets = presets,
                )
                val ok = LlamaConfig.save(this, updated)
                config = LlamaConfig.load(this)
                // 只刷新系统预设，保留当前对话历史（countTokens 会实时读 onlineMode/handle）
                convo.systemPrompt = config.systemPrompt
                onlineMode = config.onlineEnabled && config.onlineConfigured
                b.toolbar.subtitle = if (onlineMode) {
                    getString(R.string.mode_online, config.onlineModel)
                } else {
                    getString(R.string.status_idle_short)
                }
                Toast.makeText(
                    this,
                    if (ok) R.string.settings_saved else R.string.settings_save_failed,
                    Toast.LENGTH_SHORT
                ).show()
                // 保存失败要留下可排查的痕迹，而不是只闪一下 toast
                if (!ok) addSystem(getString(R.string.settings_save_failed) + "：" + configPath)
                if (ok && onlineMode) addSystem(getString(R.string.online_saved_enabled, config.onlineModel))
            }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    // ---------------- 日志 ----------------

    private fun showLogDialog() {
        val nativeLog = LlamaBridge.nativeDumpLog().ifEmpty { getString(R.string.log_empty) }
        val text = getString(R.string.config_path_line, configPath) + "\n\n" + nativeLog
        val body = android.widget.TextView(this).apply {
            this.text = text
            textSize = 11f
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.log_title)
            .setView(android.widget.ScrollView(this).apply { addView(body) })
            .setPositiveButton(R.string.log_copy) { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("LocalMind log", text))
                Toast.makeText(this, R.string.log_copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    private fun logTail(maxLines: Int = 12): String =
        LlamaBridge.nativeDumpLog().trim().lines().takeLast(maxLines).joinToString("\n")

    // ---------------- 其它 ----------------

    private fun resolveThreads(): Int {
        if (config.threads > 0) return config.threads
        return Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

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

    private companion object {
        const val REQ_PICK = 1001
        const val REQ_TREE = 1002
        const val MAX_ATTACH_CHARS = 4000
    }
}
