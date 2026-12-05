package dev.reixaforge.cardsnx.ui.theme

import android.content.Context

/** The look picked in Settings, kept on this phone (not on the Switch). */
object ThemePrefs {
    private const val FILE = "look"
    private const val THEME = "theme"

    /** The saved look; Halo when none was saved or the name is unknown (an older or newer app). */
    fun load(context: Context): AppTheme {
        val name = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(THEME, null)
        return AppTheme.entries.firstOrNull { it.name == name } ?: AppTheme.Halo
    }

    fun save(context: Context, theme: AppTheme) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(THEME, theme.name).apply()
    }
}
