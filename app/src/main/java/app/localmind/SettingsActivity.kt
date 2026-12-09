package app.localmind

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import app.localmind.databinding.ActivitySettingsBinding
import app.localmind.databinding.DialogLocalModelsBinding
import com.google.android.material.switchmaterial.SwitchMaterial

/** 设置页：把原先塞在菜单里的高级参数集中到这里。 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsBinding
    private lateinit var config: LlamaConfig
    private val prefs by lazy { getSharedPreferences("localmind", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.toolbar.setNavigationOnClickListener { finish() }
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            if (v.paddingLeft != bars.left || v.paddingTop != bars.top ||
                v.paddingRight != bars.right || v.paddingBottom != bars.bottom
            ) {
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            insets
        }
        config = LlamaConfig.load(this)
        rebuild()
    }

    override fun onResume() {
        super.onResume()
        config = LlamaConfig.load(this)
        rebuild()
    }

    // ---------------- 页面装配 ----------------

    private fun rebuild() {
        b.content.removeAllViews()
        buildGeneral()
        buildModel()
        buildOnline()
        buildAdvanced()
    }

    private fun buildGeneral() {
        val card = section(R.string.settings_section_general)
        addRow(card, getString(R.string.settings_dark_mode), nightModeLabel()) {
            showNightModeDialog()
        }
        addSwitchRow(
            card,
            getString(R.string.settings_show_cot),
            getString(R.string.settings_show_cot_desc),
            prefs.getBoolean("pref_show_cot", false),
        ) { checked ->
            prefs.edit().putBoolean("pref_show_cot", checked).apply()
        }
    }

    private fun buildModel() {
        val card = section(R.string.settings_section_model)
        addRow(card, getString(R.string.settings_model_dir), modelDirLabel()) {
            onModelDirClicked()
        }
        addRow(
            card,
            getString(R.string.settings_gen_params),
            getString(R.string.settings_gen_params_desc, config.nCtx, config.maxTokens, config.threads),
        ) { showParamsDialog() }
        addRow(
            card,
            getString(R.string.settings_prompt),
            config.systemPrompt.ifBlank { getString(R.string.settings_prompt_desc) }
                .replace('\n', ' ').take(48),
        ) { showPromptDialog() }
    }

    private fun buildOnline() {
        val card = section(R.string.settings_section_online)
        addRow(card, getString(R.string.settings_base_url), config.onlineBaseUrl.ifBlank {
            getString(R.string.settings_base_url_desc)
        }) { editOnlineText(R.string.settings_base_url, config.onlineBaseUrl) { v ->
            saveConfig(config.copy(onlineBaseUrl = normalizeUrl(v)))
        } }
        addRow(card, getString(R.string.settings_model_name), config.onlineModel.ifBlank {
            getString(R.string.settings_model_name_desc)
        }) { editOnlineText(R.string.settings_model_name, config.onlineModel) { v ->
            saveConfig(config.copy(onlineModel = v))
        } }
        addRow(
            card,
            getString(R.string.settings_api_key),
            if (config.onlineApiKey.isBlank()) getString(R.string.settings_api_key_empty)
            else getString(R.string.settings_api_key_set),
        ) { showApiKeyDialog() }
    }

    private fun buildAdvanced() {
        val card = section(R.string.settings_section_advanced)
        addSwitchRow(
            card,
            getString(R.string.settings_show_log),
            getString(R.string.settings_show_log_desc),
            prefs.getBoolean("pref_show_log", true),
        ) { checked ->
            prefs.edit().putBoolean("pref_show_log", checked).apply()
            b.content.post { rebuild() }
        }
        if (prefs.getBoolean("pref_show_log", true)) {
            addRow(card, getString(R.string.settings_view_log), getString(R.string.settings_view_log_desc)) {
                showLogDialog()
            }
        }
    }

    // ---------------- 基础组件 ----------------

    private fun section(titleRes: Int): LinearLayout {
        b.content.addView(TextView(this).apply {
            setText(titleRes)
            textSize = 12f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(dp(6), dp(22), 0, dp(8))
        })
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_settings_card)
            clipToOutline = true
        }
        b.content.addView(card)
        return card
    }

    private fun addRow(card: LinearLayout, title: String, subtitle: String?, onClick: () -> Unit) {
        if (card.childCount > 0) card.addView(rowDivider())
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(14), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        applySelectableBackground(row)
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(getColor(R.color.text_primary))
        })
        if (!subtitle.isNullOrBlank()) {
            texts.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(getColor(R.color.text_secondary))
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            })
        }
        row.addView(texts)
        row.addView(TextView(this).apply {
            text = "›"
            textSize = 20f
            setTextColor(getColor(R.color.text_tertiary))
            setPadding(dp(10), 0, 0, 0)
        })
        card.addView(row)
    }

    private fun addSwitchRow(
        card: LinearLayout,
        title: String,
        subtitle: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ) {
        if (card.childCount > 0) card.addView(rowDivider())
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(12), dp(12))
            isClickable = true
            isFocusable = true
        }
        applySelectableBackground(row)
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(getColor(R.color.text_primary))
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(3), dp(8), 0)
        })
        val sw = SwitchMaterial(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        row.setOnClickListener { sw.isChecked = !sw.isChecked }
        row.addView(texts)
        row.addView(sw)
        card.addView(row)
    }

    private fun rowDivider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1),
        ).apply { marginStart = dp(16) }
        setBackgroundColor(getColor(R.color.divider))
    }

    private fun applySelectableBackground(view: View) {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        view.setBackgroundResource(tv.resourceId)
    }

    // ---------------- 深色模式 ----------------

    private fun nightModeLabel(): String = when (
        prefs.getInt(LocalMindApp.KEY_NIGHT_MODE, androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
    ) {
        androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO -> getString(R.string.settings_dark_light)
        androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES -> getString(R.string.settings_dark_dark)
        else -> getString(R.string.settings_dark_follow)
    }

    private fun showNightModeDialog() {
        val modes = intArrayOf(
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO,
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES,
        )
        val labels = arrayOf(
            getString(R.string.settings_dark_follow),
            getString(R.string.settings_dark_light),
            getString(R.string.settings_dark_dark),
        )
        val current = modes.indexOf(
            prefs.getInt(LocalMindApp.KEY_NIGHT_MODE, modes[0])
        ).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_dark_mode)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                prefs.edit().putInt(LocalMindApp.KEY_NIGHT_MODE, modes[which]).apply()
                androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(modes[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    // ---------------- 模型目录 ----------------

    private fun modelDirLabel(): String {
        val tree = ModelDirectory.savedTree(this)
            ?: return getString(R.string.settings_model_dir_none)
        val count = ModelDirectory.scan(this, tree)?.size ?: 0
        return getString(R.string.settings_model_dir_count, count) + " · " + ModelDirectory.displayPath(tree)
    }

    private fun onModelDirClicked() {
        if (ModelDirectory.savedTree(this) == null) pickModelDir() else showModelsDialog()
    }

    private fun pickModelDir() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, ModelDirectory.defaultPickerUri())
            },
            REQ_TREE,
        )
    }

    private fun showModelsDialog() {
        val tree = ModelDirectory.savedTree(this) ?: return
        val view = DialogLocalModelsBinding.inflate(layoutInflater)
        val scanned = ModelDirectory.scan(this, tree)
        val models = scanned ?: emptyList()
        lateinit var dialog: AlertDialog
        val adapter = LocalModelAdapter(models) { model ->
            dialog.dismiss()
            setResult(RESULT_OK, Intent().putExtra(EXTRA_MODEL_URI, model.uri.toString()))
            finish()
        }
        view.list.layoutManager = LinearLayoutManager(this)
        view.list.adapter = adapter
        view.dirPath.text = ModelDirectory.displayPath(tree)
        view.changeDir.setOnClickListener {
            dialog.dismiss()
            pickModelDir()
        }
        view.empty.isVisible = models.isEmpty()
        view.empty.text = when {
            scanned == null -> getString(R.string.model_dir_unreadable)
            else -> getString(R.string.model_dir_empty)
        }
        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.model_dir_title)
            .setView(view.root)
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    @Deprecated("兼容旧 API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_TREE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ModelDirectory.saveTree(this, uri)
            Toast.makeText(this, R.string.model_dir_saved, Toast.LENGTH_SHORT).show()
            rebuild()
        }
    }

    // ---------------- 生成参数 / Prompt ----------------

    private fun showParamsDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        fun labeled(label: String, value: String): EditText {
            box.addView(TextView(this).apply {
                text = label
                textSize = 12f
                setTextColor(getColor(R.color.text_secondary))
                setPadding(0, dp(10), 0, dp(2))
            })
            val field = EditText(this).apply {
                setText(value)
                textSize = 13f
                isSingleLine = true
            }
            box.addView(field)
            return field
        }
        val nCtxField = labeled(getString(R.string.params_ctx), config.nCtx.toString())
        val maxField = labeled(getString(R.string.params_max), config.maxTokens.toString())
        val threadsField = labeled(getString(R.string.params_threads), config.threads.toString())
        val topKField = labeled(getString(R.string.params_topk), config.topK.toString())
        val topPField = labeled(getString(R.string.params_topp), config.topP.toString())
        val tempField = labeled(getString(R.string.params_temp), config.temperature.toString())

        AlertDialog.Builder(this)
            .setTitle(R.string.params_title)
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ ->
                val nCtxRaw = (nCtxField.text.toString().trim().toIntOrNull() ?: config.nCtx)
                    .coerceIn(512, 32768)
                val nCtx = (nCtxRaw / 256) * 256
                val maxTok = (maxField.text.toString().trim().toIntOrNull() ?: config.maxTokens)
                    .coerceIn(16, 8192).coerceAtMost(nCtx - 256).coerceAtLeast(16)
                val threads = (threadsField.text.toString().trim().toIntOrNull() ?: config.threads)
                    .coerceIn(0, 16)
                val topK = (topKField.text.toString().trim().toIntOrNull() ?: config.topK)
                    .coerceIn(1, 200)
                val topP = (topPField.text.toString().trim().toFloatOrNull() ?: config.topP)
                    .coerceIn(0.01f, 1f)
                val temp = (tempField.text.toString().trim().toFloatOrNull() ?: config.temperature)
                    .coerceIn(0f, 2f)
                val needsReload = nCtx != config.nCtx || threads != config.threads
                saveConfig(
                    config.copy(
                        nCtx = nCtx,
                        maxTokens = maxTok,
                        threads = threads,
                        topK = topK,
                        topP = topP,
                        temperature = temp,
                    )
                )
                if (needsReload) {
                    Toast.makeText(this, R.string.settings_params_reload, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    private fun showPromptDialog() {
        val input = EditText(this).apply {
            setText(config.systemPrompt)
            textSize = 13f
            gravity = Gravity.TOP or Gravity.START
            minLines = 6
            maxLines = 12
            setPadding(dp(16), dp(12), dp(16), dp(12))
            hint = getString(R.string.prompt_hint)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.menu_prompt)
            .setView(android.widget.ScrollView(this).apply { addView(input) })
            .setPositiveButton(R.string.save) { _, _ ->
                saveConfig(config.copy(systemPrompt = input.text.toString().trim()))
            }
            .setNeutralButton(R.string.prompt_reset) { _, _ ->
                saveConfig(config.copy(systemPrompt = LlamaConfig.DEFAULT_SYSTEM_PROMPT))
            }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    // ---------------- 在线接口 ----------------

    private fun editOnlineText(titleRes: Int, initial: String, onSave: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial)
            textSize = 14f
            isSingleLine = true
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ -> onSave(input.text.toString().trim()) }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    private fun showApiKeyDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        var visible = false
        val input = EditText(this).apply {
            setText(config.onlineApiKey)
            textSize = 14f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val eye = TextView(this).apply {
            text = getString(R.string.settings_secret_show)
            textSize = 13f
            setTextColor(getColor(R.color.brand_primary))
            setPadding(0, dp(8), 0, dp(4))
            setOnClickListener {
                visible = !visible
                input.inputType = if (visible) {
                    InputType.TYPE_CLASS_TEXT
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                input.setSelection(input.text.length)
                text = getString(if (visible) R.string.settings_secret_hide else R.string.settings_secret_show)
            }
        }
        box.addView(input)
        box.addView(eye)
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_api_key)
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                saveConfig(config.copy(onlineApiKey = input.text.toString().trim()))
            }
            .setNegativeButton(R.string.log_close, null)
            .show()
    }

    // ---------------- 日志 ----------------

    private fun showLogDialog() {
        val configPath = LlamaConfig.externalPath(this)?.absolutePath ?: "（不可用）"
        val nativeLog = LlamaBridge.nativeDumpLog().ifEmpty { getString(R.string.log_empty) }
        val text = getString(R.string.config_path_line, configPath) + "\n\n" + nativeLog
        val body = TextView(this).apply {
            this.text = text
            textSize = 11f
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
        }
        AlertDialog.Builder(this)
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

    // ---------------- 保存 ----------------

    private fun normalizeUrl(raw: String): String {
        var url = raw.trim()
        if (url.isEmpty()) return ""
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "https://$url"
        }
        return url.trimEnd('/')
    }

    private fun saveConfig(updated: LlamaConfig) {        val ok = LlamaConfig.save(this, updated)
        if (ok) {
            config = LlamaConfig.load(this)
            Toast.makeText(this, R.string.settings_saved_toast, Toast.LENGTH_SHORT).show()
            rebuild()
        } else {
            Toast.makeText(this, R.string.settings_save_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val REQ_TREE = 3001
        const val EXTRA_MODEL_URI = "model_uri"
    }
}
