package uk.wardy.shiftwake.ui.theme

/** The Appearance setting. [stored] is the value kept in the "settings" preferences. */
enum class ThemeMode(val stored: String, val label: String) {
    SYSTEM("system", "Follow phone"),
    LIGHT("light", "☀ Light"),
    DARK("dark", "🌙 Dark"),
    ;

    companion object {
        /** Unknown or missing values mean [SYSTEM]. */
        fun fromStored(value: String?): ThemeMode = entries.firstOrNull { it.stored == value } ?: SYSTEM
    }
}
