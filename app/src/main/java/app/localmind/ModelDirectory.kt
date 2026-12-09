package app.localmind

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.util.Locale

/** 模型目录里扫描到的一个 GGUF 文件。 */
data class LocalModel(
    val name: String,
    val uri: Uri,
    val sizeBytes: Long,
) {
    /** 去掉 .gguf 后缀的显示名。 */
    val displayName: String get() = name.removeSuffix(".gguf").removeSuffix(".GGUF")

    /** 从文件名提取的量化等级，如 Q4_K_M / Q8_0 / IQ2_XXS；识别不了返回 null。 */
    val quant: String? get() = ModelDirectory.parseQuant(name)

    val sizeText: String get() = ModelDirectory.formatSize(sizeBytes)
}

/**
 * 本地模型目录（SAF tree URI）。
 *
 * 用系统目录选择器授权一次，把 tree URI 存进 SharedPreferences，
 * 之后每次打开都能直接扫描，不需要任何存储权限。
 */
object ModelDirectory {

    private const val PREFS = "localmind"
    private const val KEY_TREE = "model_tree_uri"

    /** 量化标签：Q4_K_M、Q8_0、IQ2_XXS、Q4_0、F16、BF16 等。 */
    private val QUANT = Regex(
        "(?i)(?<![A-Z0-9])(IQ\\d+(?:_[A-Z0-9]+)*|Q\\d+(?:_[A-Z0-9]+)*|BF16|F16|F32)(?![A-Z0-9])"
    )

    fun parseQuant(name: String): String? =
        QUANT.find(name)?.groupValues?.get(1)?.uppercase(Locale.ROOT)

    fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> "大小未知"
        bytes >= 1L shl 30 -> String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
        bytes >= 1L shl 20 -> String.format(Locale.US, "%.0f MB", bytes / 1048576.0)
        else -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }

    fun savedTree(context: Context): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TREE, null)
            ?.let(Uri::parse)

    fun saveTree(context: Context, uri: Uri?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (uri == null) remove(KEY_TREE) else putString(KEY_TREE, uri.toString())
        }.apply()
    }

    /** 把 SAF 的 tree id 还原成用户看得懂的路径。 */
    fun displayPath(uri: Uri?): String {
        if (uri == null) return "/sdcard/Download/LocalMind"
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: return uri.toString()
        return if (docId.startsWith("primary:")) {
            "/sdcard/" + docId.removePrefix("primary:")
        } else {
            docId
        }
    }

    /** 目录选择器的初始位置：Download。 */
    fun defaultPickerUri(): Uri =
        DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Download"
        )

    /** 扫描目录第一层的 .gguf 文件，按文件名排序；读取失败返回 null。 */
    fun scan(context: Context, tree: Uri): List<LocalModel>? = runCatching {
        val treeDoc = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDoc)
        val out = ArrayList<LocalModel>()
        context.contentResolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val docId = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                if (!name.endsWith(".gguf", ignoreCase = true)) continue
                if (c.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val size = if (c.isNull(2)) 0L else c.getLong(2)
                out += LocalModel(
                    name = name,
                    uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId),
                    sizeBytes = size,
                )
            }
        }
        out.sortedBy { it.name.lowercase(Locale.ROOT) }
    }.getOrNull()
}
