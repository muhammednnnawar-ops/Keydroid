package com.muhammednawar.keydroid.ime

import com.muhammednawar.keydroid.data.KeyboardPrefs

enum class KeyType {
    CHAR,
    SHIFT,
    BACKSPACE,
    MODE_SYMBOLS,
    MODE_LETTERS,
    MODE_MORE_SYMBOLS,
    GLOBE,
    EMOJI,
    SPACE,
    RETURN,
    TASHKEEL
}

enum class KeyboardPage {
    LETTERS,
    NUMBERS_SYMBOLS,
    MORE_SYMBOLS
}

enum class ShiftState {
    OFF,
    SHIFTED,
    CAPS_LOCK
}

enum class FieldHint {
    NORMAL,
    EMAIL,
    URL
}

data class KeySpec(
    val label: String,
    val output: String = label,
    val type: KeyType = KeyType.CHAR,
    val weight: Float = 1f,
    val alternates: List<String> = emptyList(),
    val isFunctional: Boolean = type != KeyType.CHAR && type != KeyType.SPACE && type != KeyType.TASHKEEL
)

object KeyboardLayouts {

    private val EN_ALTERNATES: Map<String, List<String>> = mapOf(
        "a" to listOf("a", "à", "á", "â", "ä", "æ", "ã", "å", "ā"),
        "c" to listOf("c", "ç", "ć", "č"),
        "e" to listOf("e", "è", "é", "ê", "ë", "ē", "ė", "ę"),
        "i" to listOf("i", "î", "ï", "í", "ī", "į", "ì"),
        "l" to listOf("l", "ł"),
        "n" to listOf("n", "ñ", "ń"),
        "o" to listOf("o", "ô", "ö", "ò", "ó", "œ", "ø", "ō", "õ"),
        "s" to listOf("s", "ß", "ś", "š"),
        "u" to listOf("u", "û", "ü", "ù", "ú", "ū"),
        "y" to listOf("y", "ÿ"),
        "z" to listOf("z", "ž", "ź", "ż"),
        "-" to listOf("-", "–", "—", "•"),
        "/" to listOf("/", "\\"),
        "$" to listOf("$", "€", "£", "¥", "₩", "¢"),
        "&" to listOf("&", "§"),
        "\"" to listOf("\"", "“", "”", "«", "»", "„"),
        "." to listOf(".", "…", ".com", ".net", ".org"),
        "?" to listOf("?", "¿"),
        "!" to listOf("!", "¡"),
        "'" to listOf("'", "‘", "’", "`"),
        "%" to listOf("%", "‰"),
        "=" to listOf("=", "≈", "≠"),
        "0" to listOf("0", "°", "٠"),
        "1" to listOf("1", "١"),
        "2" to listOf("2", "٢"),
        "3" to listOf("3", "٣"),
        "4" to listOf("4", "٤"),
        "5" to listOf("5", "٥"),
        "6" to listOf("6", "٦"),
        "7" to listOf("7", "٧"),
        "8" to listOf("8", "٨"),
        "9" to listOf("9", "٩")
    )

    private val AR_ALTERNATES: Map<String, List<String>> = mapOf(
        "ا" to listOf("ا", "أ", "إ", "آ", "ٱ", "ى"),
        "ء" to listOf("ء", "أ", "إ", "ئ", "ؤ"),
        "ي" to listOf("ي", "ئ", "ى"),
        "ى" to listOf("ى", "ئ", "ي"),
        "و" to listOf("و", "ؤ"),
        "ه" to listOf("ه", "ة", "هـ"),
        "ت" to listOf("ت", "ة"),
        "ة" to listOf("ة", "ه", "ت"),
        "ل" to listOf("ل", "لا", "لأ", "لإ", "لآ"),
        "ب" to listOf("ب", "پ"),
        "ج" to listOf("ج", "چ"),
        "ف" to listOf("ف", "ڤ"),
        "ك" to listOf("ك", "گ"),
        "ز" to listOf("ز", "ژ"),
        "؟" to listOf("؟", "?", "¿"),
        "،" to listOf("،", ","),
        "؛" to listOf("؛", ";"),
        "٪" to listOf("٪", "%"),
        "١" to listOf("١", "1"),
        "٢" to listOf("٢", "2"),
        "٣" to listOf("٣", "3"),
        "٤" to listOf("٤", "4"),
        "٥" to listOf("٥", "5"),
        "٦" to listOf("٦", "6"),
        "٧" to listOf("٧", "7"),
        "٨" to listOf("٨", "8"),
        "٩" to listOf("٩", "9"),
        "٠" to listOf("٠", "0")
    )

    val ARABIC_TASHKEEL_OPTIONS: List<String> = listOf(
        "ً", "َ", "ُ", "ِ", "ّ", "ْ", "ٌ", "ٍ", "ـ", "ٰ", "ٓ"
    )

    private fun charKey(ch: String, lang: KeyboardPrefs.KeyboardLanguage, weight: Float = 1f): KeySpec {
        val map = if (lang == KeyboardPrefs.KeyboardLanguage.AR) AR_ALTERNATES else EN_ALTERNATES
        val alts = map[ch.lowercase()] ?: emptyList()
        return KeySpec(label = ch, output = ch, type = KeyType.CHAR, weight = weight, alternates = alts)
    }

    private fun numberRow(lang: KeyboardPrefs.KeyboardLanguage, arabicIndic: Boolean): List<KeySpec> {
        val digits = if (lang == KeyboardPrefs.KeyboardLanguage.AR && arabicIndic) {
            listOf("١", "٢", "٣", "٤", "٥", "٦", "٧", "٨", "٩", "٠")
        } else {
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        }
        return digits.map { charKey(it, lang) }
    }

    fun buildRows(
        language: KeyboardPrefs.KeyboardLanguage,
        page: KeyboardPage,
        shiftState: ShiftState,
        returnLabel: String,
        showNumberRow: Boolean,
        arabicIndicDigits: Boolean,
        arabicLayoutStyle: KeyboardPrefs.ArabicLayoutStyle,
        fieldHint: FieldHint
    ): List<List<KeySpec>> {
        val rows = ArrayList<List<KeySpec>>(5)
        if (showNumberRow && page == KeyboardPage.LETTERS) {
            rows.add(numberRow(language, arabicIndicDigits))
        }

        when (page) {
            KeyboardPage.LETTERS -> {
                if (language == KeyboardPrefs.KeyboardLanguage.EN) {
                    val isUpper = shiftState != ShiftState.OFF
                    fun enKey(c: String): KeySpec {
                        val display = if (isUpper) c.uppercase() else c
                        val alts = (EN_ALTERNATES[c] ?: emptyList()).map {
                            if (isUpper) it.uppercase() else it
                        }
                        return KeySpec(label = display, output = display, type = KeyType.CHAR, alternates = alts)
                    }

                    rows.add(listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p").map(::enKey))
                    rows.add(listOf("a", "s", "d", "f", "g", "h", "j", "k", "l").map(::enKey))

                    val row3 = mutableListOf<KeySpec>()
                    row3.add(KeySpec(label = "⇧", type = KeyType.SHIFT, weight = 1.48f))
                    listOf("z", "x", "c", "v", "b", "n", "m").forEach { row3.add(enKey(it)) }
                    row3.add(KeySpec(label = "⌫", type = KeyType.BACKSPACE, weight = 1.48f))
                    rows.add(row3)

                    rows.add(buildBottomRow(language, page, returnLabel, arabicIndicDigits, fieldHint))
                } else {
                    if (arabicLayoutStyle == KeyboardPrefs.ArabicLayoutStyle.ARABIC_PC) {
                        // Arabic PC layout (3 rows)
                        rows.add(listOf("ض", "ص", "ث", "ق", "ف", "غ", "ع", "ه", "خ", "ح", "ج").map { charKey(it, language) })
                        rows.add(listOf("ش", "س", "ي", "ب", "ل", "ا", "ت", "ن", "م", "ك", "ط").map { charKey(it, language) })
                        val row3 = mutableListOf<KeySpec>()
                        listOf("ئ", "ء", "ؤ", "ر", "لا", "ى", "ة", "و", "ز", "ظ", "د").forEach {
                            row3.add(charKey(it, language, weight = 0.92f))
                        }
                        row3.add(KeySpec(label = "⌫", type = KeyType.BACKSPACE, weight = 1.35f))
                        rows.add(row3)
                    } else {
                        // Exact iOS iPhone Standard Arabic layout:
                        // Row 1 (11): ض ص ث ق ف غ ع ه خ ح ج
                        // Row 2 (11): ش س ي ب ل ا ت ن م ك ة
                        // Row 3 (9 + Backspace): ء ظ ط ذ د ز ر و ى ⌫
                        rows.add(listOf("ض", "ص", "ث", "ق", "ف", "غ", "ع", "ه", "خ", "ح", "ج").map { charKey(it, language) })
                        rows.add(listOf("ش", "س", "ي", "ب", "ل", "ا", "ت", "ن", "م", "ك", "ة").map { charKey(it, language) })
                        val row3 = mutableListOf<KeySpec>()
                        listOf("ء", "ظ", "ط", "ذ", "د", "ز", "ر", "و", "ى").forEach {
                            row3.add(charKey(it, language, weight = 1.02f))
                        }
                        row3.add(KeySpec(label = "⌫", type = KeyType.BACKSPACE, weight = 1.55f))
                        rows.add(row3)
                    }

                    rows.add(buildBottomRow(language, page, returnLabel, arabicIndicDigits, fieldHint))
                }
            }

            KeyboardPage.NUMBERS_SYMBOLS -> {
                rows.add(numberRow(language, arabicIndicDigits))
                if (language == KeyboardPrefs.KeyboardLanguage.AR) {
                    rows.add(listOf("-", "/", ":", "؛", "(", ")", "$", "&", "@", "\"").map { charKey(it, language) })
                    val row3 = mutableListOf<KeySpec>()
                    row3.add(KeySpec(label = "#+=", type = KeyType.MODE_MORE_SYMBOLS, weight = 1.5f))
                    listOf(".", "،", "؟", "!", "'").forEach { row3.add(charKey(it, language, weight = 1.38f)) }
                    row3.add(KeySpec(label = "⌫", type = KeyType.BACKSPACE, weight = 1.5f))
                    rows.add(row3)
                } else {
                    rows.add(listOf("-", "/", ":", ";", "(", ")", "$", "&", "@", "\"").map { charKey(it, language) })
                    val row3 = mutableListOf<KeySpec>()
                    row3.add(KeySpec(label = "#+=", type = KeyType.MODE_MORE_SYMBOLS, weight = 1.5f))
                    listOf(".", ",", "?", "!", "'").forEach { row3.add(charKey(it, language, weight = 1.38f)) }
                    row3.add(KeySpec(label = "⌫", type = KeyType.BACKSPACE, weight = 1.5f))
                    rows.add(row3)
                }
                rows.add(buildBottomRow(language, page, returnLabel, arabicIndicDigits, fieldHint))
            }

            KeyboardPage.MORE_SYMBOLS -> {
                val pct = if (language == KeyboardPrefs.KeyboardLanguage.AR) "٪" else "%"
                rows.add(listOf("[", "]", "{", "}", "#", pct, "^", "*", "+", "=").map { charKey(it, language) })
                rows.add(listOf("_", "\\", "|", "~", "<", ">", "€", "£", "¥", "•").map { charKey(it, language) })
                val row3 = mutableListOf<KeySpec>()
                val numLabel = if (language == KeyboardPrefs.KeyboardLanguage.AR && arabicIndicDigits) "١٢٣" else "123"
                row3.add(KeySpec(label = numLabel, type = KeyType.MODE_SYMBOLS, weight = 1.5f))
                val punct = if (language == KeyboardPrefs.KeyboardLanguage.AR) {
                    listOf(".", "،", "؟", "!", "'")
                } else {
                    listOf(".", ",", "?", "!", "'")
                }
                punct.forEach { row3.add(charKey(it, language, weight = 1.38f)) }
                row3.add(KeySpec(label = "⌫", type = KeyType.BACKSPACE, weight = 1.5f))
                rows.add(row3)
                rows.add(buildBottomRow(language, page, returnLabel, arabicIndicDigits, fieldHint))
            }
        }
        return rows
    }

    private fun buildBottomRow(
        language: KeyboardPrefs.KeyboardLanguage,
        page: KeyboardPage,
        returnLabel: String,
        arabicIndicDigits: Boolean,
        fieldHint: FieldHint
    ): List<KeySpec> {
        val row = mutableListOf<KeySpec>()
        val isAr = language == KeyboardPrefs.KeyboardLanguage.AR

        val modeKey = if (page == KeyboardPage.LETTERS) {
            val label = if (isAr && arabicIndicDigits) "١٢٣" else "123"
            KeySpec(label = label, type = KeyType.MODE_SYMBOLS, weight = 1.45f)
        } else {
            val label = if (isAr) "أ ب ج" else "ABC"
            KeySpec(label = label, type = KeyType.MODE_LETTERS, weight = 1.45f)
        }
        row.add(modeKey)
        row.add(KeySpec(label = "🌐", type = KeyType.GLOBE, weight = 1.15f))

        if (isAr && page == KeyboardPage.LETTERS) {
            row.add(
                KeySpec(
                    label = language.spaceLabel,
                    output = " ",
                    type = KeyType.SPACE,
                    weight = 4.05f
                )
            )
            // Authentic iOS Arabic Tashkeel key next to Spacebar
            row.add(
                KeySpec(
                    label = "ً",
                    output = "ً",
                    type = KeyType.TASHKEEL,
                    weight = 1.15f,
                    alternates = ARABIC_TASHKEEL_OPTIONS,
                    isFunctional = false
                )
            )
        } else if (!isAr && page == KeyboardPage.LETTERS && fieldHint == FieldHint.EMAIL) {
            row.add(KeySpec(label = language.spaceLabel, output = " ", type = KeyType.SPACE, weight = 3.2f))
            row.add(charKey("@", language, weight = 1.0f))
            row.add(charKey(".", language, weight = 1.0f))
        } else if (!isAr && page == KeyboardPage.LETTERS && fieldHint == FieldHint.URL) {
            row.add(KeySpec(label = language.spaceLabel, output = " ", type = KeyType.SPACE, weight = 2.6f))
            row.add(charKey(".", language, weight = 1.0f))
            row.add(KeySpec(label = ".com", output = ".com", type = KeyType.CHAR, weight = 1.6f, alternates = listOf(".com", ".net", ".org", ".io", ".eg")))
        } else {
            row.add(
                KeySpec(
                    label = language.spaceLabel,
                    output = " ",
                    type = KeyType.SPACE,
                    weight = 5.2f
                )
            )
        }

        row.add(KeySpec(label = returnLabel, type = KeyType.RETURN, weight = 2.2f))
        return row
    }
}
