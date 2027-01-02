package app.granger.updates

import android.content.Context
import androidx.core.content.edit

class SharedUpdatePrefs(context: Context) : UpdatePrefs {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    override var tell: Boolean
        get() = prefs.getBoolean("tell", true)
        set(value) = prefs.edit { putBoolean("tell", value) }

    override var announced: Set<String>
        get() = prefs.getStringSet("announced", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet("announced", value) }

    override var announcedAt: Long
        get() = prefs.getLong("announcedAt", 0)
        set(value) = prefs.edit { putLong("announcedAt", value) }

    override var dismissed: Set<String>
        get() = prefs.getStringSet("dismissed", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet("dismissed", value) }

    override var offered: Boolean
        get() = prefs.getBoolean("offered", false)
        set(value) = prefs.edit { putBoolean("offered", value) }
}
