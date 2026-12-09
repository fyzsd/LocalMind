package app.localmind

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

class LocalMindApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val mode = getSharedPreferences("localmind", MODE_PRIVATE)
            .getInt(KEY_NIGHT_MODE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    companion object {
        const val KEY_NIGHT_MODE = "pref_night_mode"
    }
}
