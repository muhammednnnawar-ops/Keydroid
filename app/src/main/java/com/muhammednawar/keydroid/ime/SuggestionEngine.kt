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
 * 100% offline/local QuickType suggestion, Egyptian Colloquial Arabic + English dictionary,
 * auto-correction, personal bigram learning, and iOS Text Replacement engine.
 */
class SuggestionEngine(private val db: ClipDatabase?) {

    fun suggest(
        currentWord: String,
        previousWord: String,
        language: KeyboardPrefs.KeyboardLanguage,
        enablePredictive: Boolean,
        enableAutoCorrect: Boolean
    ): SuggestionResult {
        val word = currentWord.trim()

        // When between words (user just hit Space), predict the NEXT word from personal bigrams + Egyptian/English pairs!
        if (word.isEmpty()) {
            if (!enablePredictive) return SuggestionResult()
            return suggestNextWord(previousWord, language)
        }

        // 1. Check iOS Text Replacement shortcut first (highest priority, just like iOS!)
        val replacement = db?.findReplacementForShortcut(word)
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
        val isAr = language == KeyboardPrefs.KeyboardLanguage.AR
        val userMatches = db?.suggestUserWords(word, langCode, limit = 5).orEmpty()

        val isUpperStart = !isAr && word.firstOrNull()?.isUpperCase() == true
        val isAllCaps = !isAr && word.length > 1 && word.all { it.isUpperCase() }
        val normInput = ClipDatabase.normalizeForLookup(word, langCode)

        val candidates = LinkedHashSet<String>()

        // Highest priority: user's own bigram prediction matching the typed prefix!
        if (previousWord.isNotBlank()) {
            val prevNextUser = db?.suggestNextUserWords(previousWord, langCode, limit = 6).orEmpty()
            for (nxt in prevNextUser) {
                if (ClipDatabase.normalizeForLookup(nxt, langCode).startsWith(normInput)) {
                    candidates.add(if (isAr) nxt else matchCase(nxt, isUpperStart, isAllCaps))
                }
            }
        }

        // Second priority: user's own learned vocabulary (adapts to your typing style!)
        for (uWord in userMatches) {
            candidates.add(if (isAr) uWord else matchCase(uWord, isUpperStart, isAllCaps))
        }

        // Third priority: rich Egyptian Arabic or English dictionary with smart Arabic normalization
        if (isAr) {
            for (entry in NORMALIZED_AR_DICT) {
                if (entry.norm.startsWith(normInput)) {
                    candidates.add(entry.display)
                    if (candidates.size >= 6) break
                }
            }
        } else {
            for (dictWord in COMMON_EN) {
                if (dictWord.startsWith(normInput) && dictWord != normInput) {
                    candidates.add(matchCase(dictWord, isUpperStart, isAllCaps))
                    if (candidates.size >= 6) break
                }
            }
        }

        // Typo auto-correction (edit distance 1) when no exact match in dictionary
        var autoCorrection: String? = null
        if (enableAutoCorrect && normInput.length >= 2) {
            if (isAr) {
                val exact = NORMALIZED_AR_SET.contains(normInput)
                if (!exact) {
                    // Check exact colloquial/hamza fix first (e.g. "ازيك" -> "إزيك" only if user didn't learn it)
                    val typoFix = findArabicTypo(normInput)
                    if (typoFix != null && !userMatches.any { it == word }) {
                        autoCorrection = typoFix
                    }
                }
            } else if (normInput !in COMMON_EN_SET) {
                val typoFix = findEnglishTypo(normInput)
                if (typoFix != null) {
                    autoCorrection = matchCase(typoFix, isUpperStart, isAllCaps)
                }
            }
        }

        val list = candidates.filterNot { it == word }
        return if (autoCorrection != null && autoCorrection != word) {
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

    fun suggestNextWord(previousWord: String, language: KeyboardPrefs.KeyboardLanguage): SuggestionResult {
        val prev = previousWord.trim()
        if (prev.isEmpty()) return SuggestionResult()

        val langCode = language.id
        val isAr = language == KeyboardPrefs.KeyboardLanguage.AR
        val normPrev = ClipDatabase.normalizeForLookup(prev, langCode)
        val picks = LinkedHashSet<String>()

        // 1. User's OWN learned next words (learns your Egyptian & English style!)
        db?.suggestNextUserWords(prev, langCode, limit = 3)?.forEach { picks.add(it) }

        // 2. Built-in Egyptian Colloquial Arabic & English next-word pairs
        val builtInMap = if (isAr) EGYPTIAN_AR_BIGRAMS else COMMON_EN_BIGRAMS
        builtInMap[normPrev]?.forEach { picks.add(it) }

        if (picks.isEmpty()) return SuggestionResult()
        val ordered = picks.toList()
        return SuggestionResult(
            left = ordered.getOrNull(1),
            center = ordered.getOrNull(0),
            right = ordered.getOrNull(2)
        )
    }

    fun findTextReplacement(word: String): String? = db?.findReplacementForShortcut(word)

    fun learnTyping(previousWord: String, committedWord: String, language: KeyboardPrefs.KeyboardLanguage) {
        val clean = committedWord.trim()
        if (clean.length < 2) return
        val langCode = language.id
        db?.learnWord(clean, langCode)
        val prevClean = previousWord.trim()
        if (prevClean.isNotEmpty()) {
            db?.learnBigram(prevClean, clean, langCode)
        }
    }

    private fun matchCase(word: String, upperStart: Boolean, allCaps: Boolean): String {
        return when {
            allCaps -> word.uppercase(Locale.US)
            upperStart -> word.replaceFirstChar { it.uppercase(Locale.US) }
            else -> word
        }
    }

    private fun findEnglishTypo(input: String): String? {
        COMMON_EN_TYPOS[input]?.let { return it }
        for (candidate in COMMON_EN) {
            if (kotlin.math.abs(candidate.length - input.length) > 1) continue
            if (editDistanceAtMostOne(input, candidate)) return candidate
        }
        return null
    }

    private fun findArabicTypo(normInput: String): String? {
        if (normInput.length < 3) return null
        for (entry in NORMALIZED_AR_DICT) {
            if (kotlin.math.abs(entry.norm.length - normInput.length) > 1) continue
            if (editDistanceAtMostOne(normInput, entry.norm)) return entry.display
        }
        return null
    }

    private fun editDistanceAtMostOne(a: String, b: String): Boolean {
        val la = a.length
        val lb = b.length
        if (kotlin.math.abs(la - lb) > 1) return false

        if (la == lb) {
            var diffs = 0
            var firstDiff = -1
            for (i in 0 until la) {
                if (a[i] != b[i]) {
                    diffs++
                    if (diffs == 1) firstDiff = i
                    else if (diffs == 2 && i == firstDiff + 1 && a[firstDiff] == b[i] && a[i] == b[firstDiff]) {
                        continue
                    } else if (diffs > 1) {
                        return false
                    }
                }
            }
            return diffs == 1 || (diffs == 2 && a[firstDiff] == b[firstDiff + 1] && a[firstDiff + 1] == b[firstDiff])
        }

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

    private data class ArEntry(val display: String, val norm: String)

    companion object {
        private val COMMON_EN_TYPOS = mapOf(
            "teh" to "the", "hte" to "the", "adn" to "and", "taht" to "that",
            "wiht" to "with", "waht" to "what", "thsi" to "this",
            "dont" to "don't", "cant" to "can't", "wont" to "won't",
            "im" to "I'm", "ive" to "I've", "ill" to "I'll", "id" to "I'd",
            "youre" to "you're", "theyre" to "they're", "didnt" to "didn't",
            "doesnt" to "doesn't", "isnt" to "isn't", "wasnt" to "wasn't",
            "havent" to "haven't", "couldnt" to "couldn't", "wouldnt" to "wouldn't",
            "shouldnt" to "shouldn't", "recieve" to "receive", "definately" to "definitely",
            "seperate" to "separate", "becuase" to "because", "freind" to "friend"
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
        private val COMMON_EN_SET = COMMON_EN.toHashSet()

        private val COMMON_EN_BIGRAMS: Map<String, List<String>> = mapOf(
            "i" to listOf("am", "will", "have"),
            "how" to listOf("are", "is", "much"),
            "thank" to listOf("you", "god", "you!"),
            "thanks" to listOf("a", "so", "bro"),
            "see" to listOf("you", "ya", "u"),
            "good" to listOf("morning", "night", "luck"),
            "on" to listOf("my", "the", "it"),
            "let" to listOf("me", "us", "him"),
            "can" to listOf("you", "we", "i"),
            "are" to listOf("you", "we", "they"),
            "what" to listOf("is", "are", "about"),
            "where" to listOf("are", "is", "do"),
            "do" to listOf("you", "not", "it"),
            "don't" to listOf("know", "worry", "think"),
            "i'm" to listOf("on", "here", "good")
        )

        /**
         * Rich everyday Egyptian Colloquial Arabic (عامية مصرية) + essential MSA vocabulary.
         */
        private val COMMON_EGYPTIAN_AR = listOf(
            // التحيات والمجاملات المصرية
            "إزيك", "عامل", "إيه", "عاملة", "أخبارك", "الحمدلله", "الحمد", "لله", "تمام", "بخير",
            "السلام", "عليكم", "ورحمة", "الله", "وبركاته", "صباح", "الخير", "الفل", "الورد", "النور",
            "مساء", "أهلاً", "نورت", "وحشتني", "وحشني", "حبيبي", "حبيبتي", "يا", "باشا", "صاحبي",
            "كبير", "معلم", "غالي", "فندم", "تسلم", "تسلملي", "إيدك", "ربنا", "يخليك", "يبارك",
            "فيك", "يكرمك", "يعينك", "يشفيك", "شكراً", "جزيلاً", "العفو", "عفواً", "ولا", "يهمك",
            "معلش", "آسف", "حقك", "عليا", "مبروك", "ألف", "سلامة", "سلامتك", "بالتوفيق", "موفق",
            "عقبال", "كل", "سنة", "وأنت", "طيب", "بخير", "رمضان", "كريم", "عيد", "سعيد",

            // كلمات وأفعال العامية المصرية اليومية
            "عايز", "عاوز", "عايزة", "محتاج", "محتاجة", "ممكن", "ينفع", "مينفعش", "لازم", "المفروض",
            "مش", "مفيش", "مافيش", "عندي", "عندك", "عنده", "عندها", "عندنا", "معايا", "معاك",
            "معاه", "معانا", "فيها", "فيه", "فاهم", "فاهمة", "عارف", "عارفة", "شايف", "حاسس",
            "فاكر", "ناسي", "مستني", "مستنيك", "جاي", "جاية", "رايح", "نازل", "طالع", "قاعد",
            "واقف", "شغال", "شغالة", "فاضي", "مشغول", "تعبان", "نايم", "صاحي", "موجود", "مخلص",
            "خلصت", "بخلص", "هخلص", "عملت", "بعمل", "هعمل", "روحت", "بروح", "هروح", "جيت",
            "جبت", "هجيب", "بعت", "بعتلك", "هبعت", "هبعتلك", "كلمت", "كلمتك", "هكلمك", "كلمني",
            "شوف", "شوفت", "هشوف", "قول", "قولت", "قولي", "قولتلك", "هقولك", "استنى", "استني",
            "تعالى", "تعالي", "روح", "هات", "خد", "سيب", "ابعت", "ابعتلي", "اتصل", "رن",
            "افتح", "اقفل", "امسح", "انسخ", "ابعته", "نزّل", "ثبّت", "جرّب", "بجرب", "هجرب",
            "بحاول", "حاول", "ظبط", "مظبوط", "هظبط", "ظبطت", "اتظبط", "بشوف", "بكتب", "بقرأ",
            "بدور", "لقيت", "ملقتش", "قدرت", "مقدرتش", "نسيت", "فهمت", "مفهمتش", "عرفت", "معرفتش",
            "وصلت", "هوصل", "قريب", "بعيد", "بدري", "متأخر", "لسه", "خلاص", "أخيراً",

            // الروابط والظروف والتعبيرات المصرية
            "عشان", "علشان", "بس", "يعني", "طب", "طيب", "ماشي", "حاضر", "أوكي", "يلا",
            "بينا", "دلوقتي", "النهارده", "بكرة", "امبارح", "أول", "تاني", "بعدين", "قبل", "بعد",
            "شوية", "ثانية", "دقيقة", "ساعة", "يوم", "أسبوع", "شهر", "كتير", "قوي", "اوي",
            "جداً", "خالص", "فعلاً", "بجد", "والله", "بصراحة", "أكيد", "طبعاً", "صح", "غلط",
            "كده", "زي", "إزاي", "ليه", "فين", "إمتى", "مين", "كام", "بكام", "كمان",
            "برضو", "برضه", "أصلاً", "عموماً", "المهم", "بص", "بصي", "اسمع", "تخيل", "تصدق",
            "حصل", "بيحصل", "هيحصل", "مشكلة", "موضوع", "حاجة", "حاجات", "كله", "كلها", "شغل",
            "البيت", "الشارع", "المشوار", "الجامعة", "الكلية", "الشركة", "المكتب", "المحل", "الطلب", "أوردر",
            "الموبايل", "التليفون", "النت", "الواي فاي", "الفلوس", "حساب", "سعر", "عنوان", "رقم", "لوكيشن",
            "واتساب", "تليجرام", "انستا", "فيسبوك", "يوتيوب", "تيك توك", "فيديو", "صورة", "سكرين", "لينك",
            "رابط", "رسالة", "مكالمة", "فويس", "كيبورد", "الحافظة", "تحديث", "نسخة", "تطبيق", "برنامج",

            // كلمات عربية أساسية
            "في", "من", "على", "إلى", "عن", "مع", "هذا", "هذه", "ذلك", "التي",
            "الذي", "كان", "يكون", "لا", "ما", "نعم", "أنا", "أنت", "إحنا", "هم",
            "هو", "هي", "إن", "شاء", "لو", "سمحت", "تحت", "أمرك", "إذنك", "تفضل",
            "ممتاز", "رائع", "جميل", "حلو", "حلوة", "جامد", "جامدة", "تحفة", "روعة", "مفيش",
            "جديد", "قديم", "كبير", "صغير", "سريع", "بطيء", "خفيف", "تقيل", "جاهز", "تم",
            "إرسال", "بحث", "إعدادات", "مشاركة", "تصدير", "استيراد", "حفظ", "مسح", "تعديل", "إضافة"
        )

        private val NORMALIZED_AR_DICT: List<ArEntry> = COMMON_EGYPTIAN_AR
            .distinct()
            .map { ArEntry(it, ClipDatabase.normalizeArabic(it)) }

        private val NORMALIZED_AR_SET: Set<String> = NORMALIZED_AR_DICT.map { it.norm }.toHashSet()

        /**
         * Built-in Egyptian Arabic next-word predictions (keys are normalized Arabic).
         */
        private val EGYPTIAN_AR_BIGRAMS: Map<String, List<String>> = mapOf(
            "السلام" to listOf("عليكم", "عليك"),
            "عليكم" to listOf("ورحمة", "يا", "إزيك"),
            "ورحمه" to listOf("الله"),
            "الله" to listOf("وبركاته", "يخليك", "يسلمك"),
            "صباح" to listOf("الخير", "الفل", "الورد"),
            "مساء" to listOf("الخير", "الفل", "النور"),
            "عامل" to listOf("إيه", "شغل", "حاجة"),
            "عامله" to listOf("إيه", "أخبارك"),
            "ازيك" to listOf("عامل", "يا", "أخبارك"),
            "يا" to listOf("باشا", "حبيبي", "صاحبي"),
            "ان" to listOf("شاء", "الوضع", "الموضوع"),
            "شاء" to listOf("الله"),
            "الحمد" to listOf("لله"),
            "ربنا" to listOf("يخليك", "يبارك", "يكرمك"),
            "يبارك" to listOf("فيك", "لك"),
            "ولا" to listOf("يهمك", "حاجة", "إيه"),
            "مش" to listOf("عارف", "مشكلة", "قادر"),
            "مفيش" to listOf("مشكلة", "حاجة", "جديد"),
            "عايز" to listOf("أقولك", "إيه", "حاجة"),
            "عاوز" to listOf("أقولك", "إيه", "حاجة"),
            "كل" to listOf("سنة", "حاجة", "يوم"),
            "سنه" to listOf("وأنت", "جديدة"),
            "وانت" to listOf("طيب", "بخير", "كمان"),
            "تحت" to listOf("أمرك"),
            "علي" to listOf("طول", "خير", "فكرة"),
            "بعد" to listOf("إذنك", "شوية", "كده"),
            "لو" to listOf("سمحت", "ممكن", "ينفع"),
            "في" to listOf("البيت", "الشغل", "إيه"),
            "الف" to listOf("مبروك", "سلامة", "شكر"),
            "تسلم" to listOf("إيدك", "يا", "حبيبي"),
            "حقك" to listOf("عليا"),
            "بص" to listOf("يا", "كده", "دلوقتي"),
            "يلا" to listOf("بينا", "يا", "دلوقتي"),
            "تمام" to listOf("يا", "قوي", "جداً"),
            "شكرا" to listOf("جزيلاً", "يا", "قوي"),
            "ممكن" to listOf("تبعتلي", "سؤال", "نتكلم"),
            "هبعتلك" to listOf("دلوقتي", "اللينك", "الصورة"),
            "هكلمك" to listOf("دلوقتي", "بعدين", "لما"),
            "انا" to listOf("جاي", "في", "عايز"),
            "احنا" to listOf("في", "لسه", "محتاجين"),
            "انت" to listOf("فين", "عامل", "فاضي"),
            "لسه" to listOf("شوية", "مخلصتش", "بدري"),
            "خلاص" to listOf("ماشي", "تمام", "يا")
        )
    }
}
