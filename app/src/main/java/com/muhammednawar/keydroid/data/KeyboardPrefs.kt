package com.muhammednawar.keydroid.data

import android.content.Context
import android.content.SharedPreferences

class KeyboardPrefs(context: Context) {

    enum class ThemeMode(val id: String) {
        AUTO("auto"),
        LIGHT("light"),
        DARK("dark");

        companion object {
            fun fromId(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: AUTO
        }
    }

    enum class KeyboardHeight(val id: String, val scale: Float) {
        COMPACT("compact", 0.90f),
        NORMAL("normal", 1.00f),
        TALL("tall", 1.12f);

        companion object {
            fun fromId(id: String?): KeyboardHeight = entries.firstOrNull { it.id == id } ?: NORMAL
        }
    }

    enum class OneHandedMode(val id: String) {
        OFF("off"),
        LEFT("left"),
        RIGHT("right");

        companion object {
            fun fromId(id: String?): OneHandedMode = entries.firstOrNull { it.id == id } ?: OFF
        }
    }

    enum class KeyboardLanguage(val id: String, val displayName: String, val spaceLabel: String) {
        EN("en", "English", "space"),
        AR("ar", "العربية", "مسافة");

        companion object {
            fun fromId(id: String?): KeyboardLanguage = entries.firstOrNull { it.id == id } ?: EN
        }
    }

    enum class ArabicLayoutStyle(val id: String) {
        IOS_STANDARD("ios_standard"),
        ARABIC_PC("arabic_pc");

        companion object {
            fun fromId(id: String?): ArabicLayoutStyle =
                entries.firstOrNull { it.id == id } ?: IOS_STANDARD
        }
    }

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ==================== iOS All Keyboards Settings ====================

    var autoCapitalization: Boolean
        get() = sp.getBoolean(KEY_AUTO_CAP, true)
        set(v) = sp.edit().putBoolean(KEY_AUTO_CAP, v).apply()

    var autoCorrection: Boolean
        get() = sp.getBoolean(KEY_AUTO_CORRECT, true)
        set(v) = sp.edit().putBoolean(KEY_AUTO_CORRECT, v).apply()

    var predictiveText: Boolean
        get() = sp.getBoolean(KEY_PREDICTIVE, true)
        set(v) = sp.edit().putBoolean(KEY_PREDICTIVE, v).apply()

    var enableCapsLock: Boolean
        get() = sp.getBoolean(KEY_CAPS_LOCK, true)
        set(v) = sp.edit().putBoolean(KEY_CAPS_LOCK, v).apply()

    var smartPunctuation: Boolean
        get() = sp.getBoolean(KEY_SMART_PUNCT, true)
        set(v) = sp.edit().putBoolean(KEY_SMART_PUNCT, v).apply()

    var characterPreview: Boolean
        get() = sp.getBoolean(KEY_CHAR_PREVIEW, true)
        set(v) = sp.edit().putBoolean(KEY_CHAR_PREVIEW, v).apply()

    var periodShortcut: Boolean
        get() = sp.getBoolean(KEY_PERIOD_SHORTCUT, true)
        set(v) = sp.edit().putBoolean(KEY_PERIOD_SHORTCUT, v).apply()

    var spacebarTrackpad: Boolean
        get() = sp.getBoolean(KEY_SPACEBAR_TRACKPAD, true)
        set(v) = sp.edit().putBoolean(KEY_SPACEBAR_TRACKPAD, v).apply()

    var smartDelete: Boolean
        get() = sp.getBoolean(KEY_SMART_DELETE, true)
        set(v) = sp.edit().putBoolean(KEY_SMART_DELETE, v).apply()

    // ==================== Sound & Haptics ====================

    var keyClickSound: Boolean
        get() = sp.getBoolean(KEY_SOUND, true)
        set(v) = sp.edit().putBoolean(KEY_SOUND, v).apply()

    var hapticFeedback: Boolean
        get() = sp.getBoolean(KEY_HAPTIC, true)
        set(v) = sp.edit().putBoolean(KEY_HAPTIC, v).apply()

    // ==================== Appearance & Layout ====================

    var themeMode: ThemeMode
        get() = ThemeMode.fromId(sp.getString(KEY_THEME, ThemeMode.AUTO.id))
        set(v) = sp.edit().putString(KEY_THEME, v.id).apply()

    var keyboardHeight: KeyboardHeight
        get() = KeyboardHeight.fromId(sp.getString(KEY_HEIGHT, KeyboardHeight.NORMAL.id))
        set(v) = sp.edit().putString(KEY_HEIGHT, v.id).apply()

    var oneHandedMode: OneHandedMode
        get() = OneHandedMode.fromId(sp.getString(KEY_ONE_HANDED, OneHandedMode.OFF.id))
        set(v) = sp.edit().putString(KEY_ONE_HANDED, v.id).apply()

    var showNumberRow: Boolean
        get() = sp.getBoolean(KEY_NUMBER_ROW, false)
        set(v) = sp.edit().putBoolean(KEY_NUMBER_ROW, v).apply()

    // ==================== Languages ====================

    var activeLanguage: KeyboardLanguage
        get() = KeyboardLanguage.fromId(sp.getString(KEY_ACTIVE_LANG, KeyboardLanguage.EN.id))
        set(v) = sp.edit().putString(KEY_ACTIVE_LANG, v.id).apply()

    var arabicIndicDigits: Boolean
        get() = sp.getBoolean(KEY_ARABIC_INDIC_DIGITS, true)
        set(v) = sp.edit().putBoolean(KEY_ARABIC_INDIC_DIGITS, v).apply()

    var arabicLayoutStyle: ArabicLayoutStyle
        get() = ArabicLayoutStyle.fromId(sp.getString(KEY_ARABIC_LAYOUT, ArabicLayoutStyle.IOS_STANDARD.id))
        set(v) = sp.edit().putString(KEY_ARABIC_LAYOUT, v.id).apply()

    // ==================== Clipboard (Cliproid) Settings ====================

    var clipboardAutoSave: Boolean
        get() = sp.getBoolean(KEY_CLIP_AUTO_SAVE, true)
        set(v) = sp.edit().putBoolean(KEY_CLIP_AUTO_SAVE, v).apply()

    var skipSensitive: Boolean
        get() = sp.getBoolean(KEY_SKIP_SENSITIVE, true)
        set(v) = sp.edit().putBoolean(KEY_SKIP_SENSITIVE, v).apply()

    var deduplicate: Boolean
        get() = sp.getBoolean(KEY_DEDUPLICATE, true)
        set(v) = sp.edit().putBoolean(KEY_DEDUPLICATE, v).apply()

    var showQuickPasteBar: Boolean
        get() = sp.getBoolean(KEY_QUICK_PASTE_BAR, true)
        set(v) = sp.edit().putBoolean(KEY_QUICK_PASTE_BAR, v).apply()

    var dictionaryResetAt: Long
        get() = sp.getLong(KEY_DICT_RESET_AT, 0L)
        set(v) = sp.edit().putLong(KEY_DICT_RESET_AT, v).apply()

    // ==================== Recent Emojis ====================

    fun getRecentEmojis(): List<String> {
        val raw = sp.getString(KEY_RECENT_EMOJIS, "") ?: ""
        if (raw.isEmpty()) return DEFAULT_RECENT_EMOJIS
        return raw.split("\u001F").filter { it.isNotEmpty() }
    }

    fun recordRecentEmoji(emoji: String) {
        val list = getRecentEmojis().toMutableList()
        list.remove(emoji)
        list.add(0, emoji)
        val trimmed = list.take(32)
        sp.edit().putString(KEY_RECENT_EMOJIS, trimmed.joinToString("\u001F")).apply()
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        private const val PREFS_NAME = "keydroid_prefs"

        private const val KEY_AUTO_CAP = "auto_cap"
        private const val KEY_AUTO_CORRECT = "auto_correct"
        private const val KEY_PREDICTIVE = "predictive_text"
        private const val KEY_CAPS_LOCK = "caps_lock"
        private const val KEY_SMART_PUNCT = "smart_punct"
        private const val KEY_CHAR_PREVIEW = "char_preview"
        private const val KEY_PERIOD_SHORTCUT = "period_shortcut"
        private const val KEY_SPACEBAR_TRACKPAD = "spacebar_trackpad"
        private const val KEY_SMART_DELETE = "smart_delete"

        private const val KEY_SOUND = "key_sound"
        private const val KEY_HAPTIC = "haptic"

        private const val KEY_THEME = "theme_mode"
        private const val KEY_HEIGHT = "keyboard_height"
        private const val KEY_ONE_HANDED = "one_handed"
        private const val KEY_NUMBER_ROW = "show_number_row"

        private const val KEY_ACTIVE_LANG = "active_lang"
        private const val KEY_ARABIC_INDIC_DIGITS = "arabic_indic_digits"
        private const val KEY_ARABIC_LAYOUT = "arabic_layout"

        private const val KEY_CLIP_AUTO_SAVE = "clip_auto_save"
        private const val KEY_SKIP_SENSITIVE = "skip_sensitive"
        private const val KEY_DEDUPLICATE = "deduplicate"
        private const val KEY_QUICK_PASTE_BAR = "quick_paste_bar"
        private const val KEY_RECENT_EMOJIS = "recent_emojis"
        private const val KEY_DICT_RESET_AT = "dict_reset_at"

        private val DEFAULT_RECENT_EMOJIS = listOf(
            "😂", "❤️", "😍", "🔥", "👍", "😭", "🙏", "😊",
            "🥰", "✨", "🎉", "💯", "😎", "🤔", "👏", "🫶"
        )
    }
}
