package app.localmind

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import app.localmind.databinding.ActivityAboutBinding

/** 关于页：版本、技术栈、开源声明与仓库入口。 */
class AboutActivity : AppCompatActivity() {

    private lateinit var b: ActivityAboutBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        b = ActivityAboutBinding.inflate(layoutInflater)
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

        val version = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull().orEmpty()
        b.version.text = getString(R.string.about_version, version)

        b.github.setOnClickListener {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL)))
            }.onFailure {
                Toast.makeText(this, R.string.about_github, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private companion object {
        const val GITHUB_URL = "https://github.com/fyzsd/LocalMind"
    }
}
