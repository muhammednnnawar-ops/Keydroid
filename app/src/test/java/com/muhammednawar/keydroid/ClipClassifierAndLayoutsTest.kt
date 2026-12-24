package com.muhammednawar.keydroid

import com.muhammednawar.keydroid.data.ClipCategory
import com.muhammednawar.keydroid.data.ClipClassifier
import com.muhammednawar.keydroid.data.ClipDatabase
import com.muhammednawar.keydroid.data.KeyboardPrefs
import com.muhammednawar.keydroid.ime.FieldHint
import com.muhammednawar.keydroid.ime.KeyboardLayouts
import com.muhammednawar.keydroid.ime.KeyboardPage
import com.muhammednawar.keydroid.ime.KeyType
import com.muhammednawar.keydroid.ime.ShiftState
import com.muhammednawar.keydroid.ime.SuggestionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipClassifierAndLayoutsTest {

    @Test
    fun classifiesAllCliproidCategoriesAccurately() {
        assertEquals(ClipCategory.YOUTUBE_SHORTS, ClipClassifier.classify("https://www.youtube.com/shorts/abc123"))
        assertEquals(ClipCategory.YOUTUBE_VIDEO, ClipClassifier.classify("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals(ClipCategory.INSTAGRAM_REEL, ClipClassifier.classify("https://www.instagram.com/reel/Cx12345/"))
        assertEquals(ClipCategory.INSTAGRAM_PROFILE, ClipClassifier.classify("https://instagram.com/muhammednawar"))
        assertEquals(ClipCategory.INSTAGRAM_POST, ClipClassifier.classify("https://www.instagram.com/p/Cx9999/"))
        assertEquals(ClipCategory.TIKTOK, ClipClassifier.classify("https://vm.tiktok.com/ZM1234/"))
        assertEquals(ClipCategory.FACEBOOK, ClipClassifier.classify("https://fb.watch/xyz/"))
        assertEquals(ClipCategory.TWITTER_X, ClipClassifier.classify("https://x.com/user/status/123"))
        assertEquals(ClipCategory.TELEGRAM, ClipClassifier.classify("https://t.me/channel"))
        assertEquals(ClipCategory.WHATSAPP, ClipClassifier.classify("https://wa.me/201001234567"))
        assertEquals(ClipCategory.LINK, ClipClassifier.classify("https://developer.android.com/guide"))
        assertEquals(ClipCategory.EMAIL, ClipClassifier.classify("user@example.com"))
        assertEquals(ClipCategory.PHONE, ClipClassifier.classify("+20 100 123 4567"))
        assertEquals(ClipCategory.TEXT, ClipClassifier.classify("السلام عليكم ورحمة الله"))
    }

    @Test
    fun iosArabicStandardLayoutPlacesGlobeLeftOfSpacebar() {
        val rows = KeyboardLayouts.buildRows(
            language = KeyboardPrefs.KeyboardLanguage.AR,
            page = KeyboardPage.LETTERS,
            shiftState = ShiftState.OFF,
            returnLabel = "رجوع",
            showNumberRow = false,
            arabicIndicDigits = true,
            arabicLayoutStyle = KeyboardPrefs.ArabicLayoutStyle.IOS_STANDARD,
            fieldHint = FieldHint.NORMAL
        )
        assertEquals(4, rows.size)
        assertEquals(11, rows[0].size) // ض ص ث ق ف غ ع ه خ ح ج
        assertEquals(11, rows[1].size) // ش س ي ب ل ا ت ن م ك ة
        assertEquals(10, rows[2].size) // 9 letters + Backspace
        assertEquals(6, rows[3].size)  // ١٢٣, emoji, globe, space(ع), ◌ً, return

        assertEquals(KeyType.EMOJI, rows[3][1].type)
        assertEquals(KeyType.GLOBE, rows[3][2].type)
        assertEquals(KeyType.SPACE, rows[3][3].type)
        assertEquals("ع", rows[3][3].spaceCornerBadge)

        val tashkeelKey = rows[3][4]
        assertEquals(KeyType.TASHKEEL, tashkeelKey.type)
        assertEquals(11, tashkeelKey.alternates.size)
        assertEquals(7, tashkeelKey.defaultAlternateIndex)
        assertEquals("\u064B", tashkeelKey.alternates[tashkeelKey.defaultAlternateIndex])
    }

    @Test
    fun iosEnglishPlacesGlobeLeftOfSpacebar() {
        val rows = KeyboardLayouts.buildRows(
            language = KeyboardPrefs.KeyboardLanguage.EN,
            page = KeyboardPage.LETTERS,
            shiftState = ShiftState.SHIFTED,
            returnLabel = "go",
            showNumberRow = false,
            arabicIndicDigits = false,
            arabicLayoutStyle = KeyboardPrefs.ArabicLayoutStyle.IOS_STANDARD,
            fieldHint = FieldHint.URL
        )
        assertEquals(4, rows.size)
        assertEquals("Q", rows[0][0].label)
        assertEquals(KeyType.EMOJI, rows[3][1].type)
        assertEquals(KeyType.GLOBE, rows[3][2].type)
        assertEquals(KeyType.SPACE, rows[3][3].type)
        assertEquals("A", rows[3][3].spaceCornerBadge)
        assertTrue(rows[3].any { it.label == ".com" })
    }

    @Test
    fun egyptianArabicSuggestionsAndNextWordPredictionsWork() {
        assertEquals("ازيك", ClipDatabase.normalizeArabic("إزيك"))
        assertEquals("النهارده", ClipDatabase.normalizeArabic("النهاردة"))

        val engine = SuggestionEngine(db = null)

        // Prefix prediction with Egyptian Arabic normalization ("ازي" -> "إزيك")
        val prefix = engine.suggest(
            currentWord = "ازي",
            previousWord = "",
            language = KeyboardPrefs.KeyboardLanguage.AR,
            enablePredictive = true,
            enableAutoCorrect = true
        )
        assertTrue(prefix.center == "إزيك" || prefix.right == "إزيك")

        // Next-word prediction after "عامل " -> "إيه"
        val nextWord = engine.suggest(
            currentWord = "",
            previousWord = "عامل",
            language = KeyboardPrefs.KeyboardLanguage.AR,
            enablePredictive = true,
            enableAutoCorrect = true
        )
        assertEquals("إيه", nextWord.center)

        // Next-word prediction after "صباح " -> "الخير" / "الفل"
        val morning = engine.suggest(
            currentWord = "",
            previousWord = "صباح",
            language = KeyboardPrefs.KeyboardLanguage.AR,
            enablePredictive = true,
            enableAutoCorrect = true
        )
        assertEquals("الخير", morning.center)
    }

    @Test
    fun appleStyleConservativeAutocorrectRejectionAndLearningWork() {
        val engine = SuggestionEngine(db = null)

        // Valid Egyptian inflections, slang, and real Arabic words that look like transpositions
        // must NEVER be falsely auto-corrected!
        for (validWord in listOf("هعمله", "شغالين", "كلامك", "ياخويا", "ازيكو", "عالم", "علمت", "قلب", "قبل")) {
            val res = engine.suggest(
                currentWord = validWord,
                previousWord = "",
                language = KeyboardPrefs.KeyboardLanguage.AR,
                enablePredictive = true,
                enableAutoCorrect = true
            )
            assertTrue("Should not falsely autocorrect $validWord", !res.centerIsAutoCorrect)
        }

        // Clear unambiguous typo IS auto-corrected initially ("مكمن" -> "ممكن")
        val typoRes = engine.suggest(
            currentWord = "مكمن",
            previousWord = "",
            language = KeyboardPrefs.KeyboardLanguage.AR,
            enablePredictive = true,
            enableAutoCorrect = true
        )
        assertTrue(typoRes.centerIsAutoCorrect)
        assertEquals("ممكن", typoRes.center)

        // Rejecting the auto-correction immediately whitelists it so it is NEVER corrected again
        engine.rejectAutoCorrectionAndLearn("مكمن", "", KeyboardPrefs.KeyboardLanguage.AR)
        val afterReject = engine.suggest(
            currentWord = "مكمن",
            previousWord = "",
            language = KeyboardPrefs.KeyboardLanguage.AR,
            enablePredictive = true,
            enableAutoCorrect = true
        )
        assertTrue(!afterReject.centerIsAutoCorrect)

        // Personal learning immediately surfaces custom words on prefix AND next-word bigram
        engine.recordInMemoryLearning("يا", "ياخويا", KeyboardPrefs.KeyboardLanguage.AR)
        val prefixLearned = engine.suggest(
            currentWord = "ياخ",
            previousWord = "",
            language = KeyboardPrefs.KeyboardLanguage.AR,
            enablePredictive = true,
            enableAutoCorrect = true
        )
        assertEquals("ياخويا", prefixLearned.center)

        val nextLearned = engine.suggest(
            currentWord = "",
            previousWord = "يا",
            language = KeyboardPrefs.KeyboardLanguage.AR,
            enablePredictive = true,
            enableAutoCorrect = true
        )
        assertEquals("ياخويا", nextLearned.center)
    }

    @Test
    fun updateCheckerSemverComparisonWorks() {
        assertTrue(com.muhammednawar.keydroid.data.UpdateChecker.isSemverNewer("1.0.5", "1.0.4"))
        assertTrue(com.muhammednawar.keydroid.data.UpdateChecker.isSemverNewer("1.1.0", "1.0.9"))
        assertTrue(!com.muhammednawar.keydroid.data.UpdateChecker.isSemverNewer("1.0.4", "1.0.4"))
        assertTrue(!com.muhammednawar.keydroid.data.UpdateChecker.isSemverNewer("1.0.3", "1.0.4"))
    }
}
