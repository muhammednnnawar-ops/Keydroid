package com.muhammednawar.keydroid.ime

import com.muhammednawar.keydroid.data.ClipDatabase
import com.muhammednawar.keydroid.data.KeyboardPrefs
import java.util.Locale

data class SuggestionResult(
    val left: String? = null,
    val center: String? = null,
    val right: String? = null,
    val centerIsReplacement: Boolean = false,
    val centerIsAutoCorrect: Boolean = false
)

/**
 * 100% offline/local QuickType suggestion, auto-correction, and iOS Text Replacement engine.
 */
class SuggestionEngine(private val db: ClipDatabase) {

    fun suggest(
        currentWord: String,
        language: KeyboardPrefs.KeyboardLanguage,
        enablePredictive: Boolean,
        enableAutoCorrect: Boolean
    ): SuggestionResult {
        val word = currentWord.trim()
        if (word.isEmpty()) return SuggestionResult()

        // 1. Check iOS Text Replacement shortcut first (highest priority, just like iOS!)
        val replacement = db.findReplacementForShortcut(word)
        if (replacement != null) {
            return SuggestionResult(
                left = "\"$word\"",
                center = replacement,
                right = null,
                centerIsReplacement = true
            )
        }

        if (!enablePredictive && !enableAutoCorrect) {
            return SuggestionResult()
        }

        val langCode = language.id
        val userMatches = db.suggestUserWords(word, langCode, limit = 4)
        val builtInList = if (language == KeyboardPrefs.KeyboardLanguage.AR) COMMON_AR else COMMON_EN

        val isUpperStart = language == KeyboardPrefs.KeyboardLanguage.EN &&
            word.firstOrNull()?.isUpperCase() == true
        val isAllCaps = language == KeyboardPrefs.KeyboardLanguage.EN &&
            word.length > 1 && word.all { it.isUpperCase() }
        val lower = if (language == KeyboardPrefs.KeyboardLanguage.EN) word.lowercase(Locale.US) else word

        val candidates = LinkedHashSet<String>()
        userMatches.forEach { candidates.add(matchCase(it, isUpperStart, isAllCaps)) }

        // Prefix matches from built-in dictionary
        for (dictWord in builtInList) {
            if (dictWord.startsWith(lower) && dictWord != lower) {
                candidates.add(matchCase(dictWord, isUpperStart, isAllCaps))
                if (candidates.size >= 4) break
            }
        }

        // Typo auto-correction (edit distance 1) for English & Arabic when no exact dict match
        var autoCorrection: String? = null
        if (enableAutoCorrect && lower.length >= 2 && lower !in builtInList) {
            val typoFix = findTypoCorrection(lower, builtInList)
            if (typoFix != null) {
                autoCorrection = matchCase(typoFix, isUpperStart, isAllCaps)
            }
        }

        val list = candidates.filterNot { it.equals(word, ignoreCase = false) }
        return if (autoCorrection != null) {
            SuggestionResult(
                left = "\"$word\"",
                center = autoCorrection,
                right = list.firstOrNull { !it.equals(autoCorrection, ignoreCase = true) },
                centerIsAutoCorrect = true
            )
        } else {
            SuggestionResult(
                left = "\"$word\"",
                center = list.getOrNull(0),
                right = list.getOrNull(1)
            )
        }
    }

    fun findTextReplacement(word: String): String? = db.findReplacementForShortcut(word)

    fun learnWord(word: String, language: KeyboardPrefs.KeyboardLanguage) {
        if (word.length >= 2) {
            db.learnWord(word, language.id)
        }
    }

    private fun matchCase(word: String, upperStart: Boolean, allCaps: Boolean): String {
        return when {
            allCaps -> word.uppercase(Locale.US)
            upperStart -> word.replaceFirstChar { it.uppercase(Locale.US) }
            else -> word
        }
    }

    private fun findTypoCorrection(input: String, dict: List<String>): String? {
        // Check common instant English contractions/typos first
        COMMON_TYPOS[input]?.let { return it }

        for (candidate in dict) {
            if (kotlin.math.abs(candidate.length - input.length) > 1) continue
            if (editDistanceAtMostOne(input, candidate)) {
                return candidate
            }
        }
        return null
    }

    private fun editDistanceAtMostOne(a: String, b: String): Boolean {
        val la = a.length
        val lb = b.length
        if (kotlin.math.abs(la - lb) > 1) return false

        // Adjacent transposition (e.g. "teh" -> "the")
        if (la == lb) {
            var diffs = 0
            var firstDiff = -1
            for (i in 0 until la) {
                if (a[i] != b[i]) {
                    diffs++
                    if (diffs == 1) firstDiff = i
                    else if (diffs == 2 && i == firstDiff + 1 && a[firstDiff] == b[i] && a[i] == b[firstDiff]) {
                        // Valid transposition, check rest
                        continue
                    } else if (diffs > 1) {
                        return false
                    }
                }
            }
            return diffs == 1 || (diffs == 2 && a[firstDiff] == b[firstDiff + 1] && a[firstDiff + 1] == b[firstDiff])
        }

        // Single insertion / deletion
        val shorter = if (la < lb) a else b
        val longer = if (la < lb) b else a
        var i = 0
        var j = 0
        var skipped = false
        while (i < shorter.length && j < longer.length) {
            if (shorter[i] == longer[j]) {
                i++
                j++
            } else {
                if (skipped) return false
                skipped = true
                j++
            }
        }
        return true
    }

    companion object {
        private val COMMON_TYPOS = mapOf(
            "teh" to "the",
            "hte" to "the",
            "adn" to "and",
            "taht" to "that",
            "wiht" to "with",
            "waht" to "what",
            "thsi" to "this",
            "dont" to "don't",
            "cant" to "can't",
            "wont" to "won't",
            "im" to "I'm",
            "ive" to "I've",
            "ill" to "I'll",
            "id" to "I'd",
            "youre" to "you're",
            "theyre" to "they're",
            "didnt" to "didn't",
            "doesnt" to "doesn't",
            "isnt" to "isn't",
            "wasnt" to "wasn't",
            "havent" to "haven't",
            "couldnt" to "couldn't",
            "wouldnt" to "wouldn't",
            "shouldnt" to "shouldn't",
            "recieve" to "receive",
            "definately" to "definitely",
            "seperate" to "separate",
            "becuase" to "because",
            "freind" to "friend"
        )

        private val COMMON_EN = listOf(
            "the", "be", "to", "of", "and", "in", "that", "have", "it", "for",
            "not", "on", "with", "he", "as", "you", "do", "at", "this", "but",
            "his", "by", "from", "they", "we", "say", "her", "she", "or", "an",
            "will", "my", "one", "all", "would", "there", "their", "what", "so", "up",
            "out", "if", "about", "who", "get", "which", "go", "me", "when", "make",
            "can", "like", "time", "no", "just", "him", "know", "take", "people", "into",
            "year", "your", "good", "some", "could", "them", "see", "other", "than", "then",
            "now", "look", "only", "come", "its", "over", "think", "also", "back", "after",
            "use", "two", "how", "our", "work", "first", "well", "way", "even", "new",
            "want", "because", "any", "these", "give", "day", "most", "us", "hello", "thanks",
            "thank", "please", "sorry", "okay", "sure", "great", "awesome", "today", "tomorrow", "tonight",
            "morning", "evening", "night", "love", "happy", "send", "call", "message", "email", "phone",
            "address", "home", "office", "meeting", "project", "update", "ready", "done", "working", "waiting",
            "keyboard", "clipboard", "android", "download", "share", "copy", "paste", "search", "settings", "password"
        )

        private val COMMON_AR = listOf(
            "في", "من", "على", "إلى", "عن", "مع", "هذا", "هذه", "ذلك", "التي",
            "الذي", "كان", "يكون", "لا", "ما", "نعم", "أهلاً", "مرحباً", "السلام", "عليكم",
            "ورحمة", "الله", "وبركاته", "صباح", "الخير", "مساء", "شكراً", "جزيلاً", "عفواً", "تمام",
            "إن", "شاء", "الحمد", "لله", "ممتاز", "رائع", "جميل", "جداً", "الآن", "اليوم",
            "غداً", "أمس", "بكرة", "النهارده", "إزيك", "عامل", "إيه", "الحمدلله", "طيب", "ماشي",
            "حاضر", "ثانية", "دقيقة", "ساعة", "شوية", "كده", "عشان", "عايز", "محتاج", "ممكن",
            "لو", "سمحت", "بعد", "إذنك", "تفضل", "مبروك", "بالتوفيق", "ربنا", "يبارك", "فيك",
            "جزاك", "خيراً", "آسف", "معلش", "ولا", "يهمك", "أكيد", "طبعاً", "فعلاً", "بصراحة",
            "المشروع", "الشغل", "البيت", "الرقم", "العنوان", "الرابط", "الصورة", "الفيديو", "الرسالة", "التطبيق",
            "الكيبورد", "الحافظة", "النسخ", "اللصق", "الإعدادات", "التحديث", "جاهز", "تم", "إرسال", "بحث"
        )
    }
}
