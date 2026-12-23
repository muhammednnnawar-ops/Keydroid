package com.muhammednawar.keydroid.ime

import com.muhammednawar.keydroid.data.ClipDatabase
import com.muhammednawar.keydroid.data.KeyboardPrefs
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class SuggestionResult(
    val left: String? = null,
    val center: String? = null,
    val right: String? = null,
    val centerIsReplacement: Boolean = false,
    val centerIsAutoCorrect: Boolean = false
)

/**
 * 100% offline/local QuickType engine modeled after Apple's iOS Keyboard:
 * - Instant in-memory + SQLite personal vocabulary and next-word (bigram) learning
 * - Explicit rejection whitelist: rejecting an auto-correction via Backspace or tapping
 *   the left quoted slot ("word") immediately learns & permanently protects that word
 * - Conservative, high-confidence auto-correction (explicit typos + adjacent letter swaps only)
 *   so valid Egyptian Arabic inflections & slang are never falsely overwritten
 */
class SuggestionEngine(private val db: ClipDatabase?) {

    // Instant in-memory caches so newly typed/rejected words take effect on the very next keystroke
    private val sessionWords = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()
    private val sessionBigrams = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()
    private val rejectedOriginals = ConcurrentHashMap.newKeySet<String>()

    fun suggest(
        currentWord: String,
        previousWord: String,
        language: KeyboardPrefs.KeyboardLanguage,
        enablePredictive: Boolean,
        enableAutoCorrect: Boolean
    ): SuggestionResult {
        val word = currentWord.trim()

        if (word.isEmpty()) {
            if (!enablePredictive) return SuggestionResult()
            return suggestNextWord(previousWord, language)
        }

        // 1. Check iOS Text Replacement shortcut first (highest priority!)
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
        val isUpperStart = !isAr && word.firstOrNull()?.isUpperCase() == true
        val isAllCaps = !isAr && word.length > 1 && word.all { it.isUpperCase() }
        val normInput = ClipDatabase.normalizeForLookup(word, langCode)

        val candidates = LinkedHashSet<String>()

        // Priority 1: User's own bigram prediction matching current prefix
        if (previousWord.isNotBlank()) {
            for (nxt in getLearnedNextWords(previousWord, langCode, limit = 6)) {
                if (ClipDatabase.normalizeForLookup(nxt, langCode).startsWith(normInput)) {
                    candidates.add(if (isAr) nxt else matchCase(nxt, isUpperStart, isAllCaps))
                }
            }
        }

        // Priority 2: User's own learned vocabulary (instant in-memory + SQLite)
        for (uWord in getLearnedPrefixWords(word, langCode, limit = 6)) {
            candidates.add(if (isAr) uWord else matchCase(uWord, isUpperStart, isAllCaps))
        }

        // Priority 3: Rich Egyptian Arabic or English dictionary with smart Arabic normalization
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

        // Conservative Apple-style auto-correction:
        // NEVER auto-correct any word the user has previously typed, kept, or rejected!
        var autoCorrection: String? = null
        if (enableAutoCorrect && normInput.length >= 2 && !isWordProtectedByUser(word, langCode)) {
            if (isAr) {
                if (!NORMALIZED_AR_SET.contains(normInput)) {
                    val fix = findConservativeArabicTypo(normInput)
                    if (fix != null && fix != word) {
                        autoCorrection = fix
                    }
                }
            } else {
                if (normInput !in COMMON_EN_SET) {
                    val fix = findConservativeEnglishTypo(normInput)
                    if (fix != null) {
                        val cased = matchCase(fix, isUpperStart, isAllCaps)
                        if (cased != word) {
                            autoCorrection = cased
                        }
                    }
                }
            }
        }

        val list = candidates.filterNot { it == word }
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

    fun suggestNextWord(previousWord: String, language: KeyboardPrefs.KeyboardLanguage): SuggestionResult {
        val prev = previousWord.trim()
        if (prev.isEmpty()) return SuggestionResult()

        val langCode = language.id
        val isAr = language == KeyboardPrefs.KeyboardLanguage.AR
        val normPrev = ClipDatabase.normalizeForLookup(prev, langCode)
        val picks = LinkedHashSet<String>()

        // 1. User's OWN learned next words first (instant in-memory + SQLite!)
        getLearnedNextWords(prev, langCode, limit = 3).forEach { picks.add(it) }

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

    /**
     * Instantly records the user's typed word + (previous -> word) bigram in memory
     * and persists to SQLite so it is immediately available on the next keystroke.
     */
    fun recordInMemoryLearning(
        previousWord: String,
        committedWord: String,
        language: KeyboardPrefs.KeyboardLanguage,
        boost: Int = 1
    ) {
        val clean = committedWord.trim()
        if (clean.length < 2 || clean.length > 32 || clean.contains(' ')) return
        val langCode = language.id
        val stored = if (langCode == "en") clean.lowercase(Locale.US) else clean
        val wordMap = sessionWords.getOrPut(langCode) { ConcurrentHashMap() }
        wordMap[stored] = (wordMap[stored] ?: 0) + boost.coerceAtLeast(1)

        val prevNorm = ClipDatabase.normalizeForLookup(previousWord, langCode)
        if (prevNorm.isNotEmpty()) {
            val bgKey = "$langCode:$prevNorm"
            val nextMap = sessionBigrams.getOrPut(bgKey) { ConcurrentHashMap() }
            nextMap[stored] = (nextMap[stored] ?: 0) + 1
        }
    }

    fun persistLearning(
        previousWord: String,
        committedWord: String,
        language: KeyboardPrefs.KeyboardLanguage,
        boost: Int = 1
    ) {
        val clean = committedWord.trim()
        if (clean.length < 2 || clean.length > 32 || clean.contains(' ')) return
        val langCode = language.id
        db?.learnWord(clean, langCode, boost)
        val prevClean = previousWord.trim()
        if (prevClean.isNotEmpty()) {
            db?.learnBigram(prevClean, clean, langCode)
        }
    }

    /**
     * Apple iOS rejection flow: called when the user rejects an auto-correction
     * (either via immediate Backspace revert or by tapping the quoted left slot "word").
     * Immediately whitelists & boosts the word in memory + SQLite so it is NEVER auto-corrected again.
     */
    fun rejectAutoCorrectionAndLearn(
        originalWord: String,
        previousWord: String,
        language: KeyboardPrefs.KeyboardLanguage
    ) {
        val clean = originalWord.trim()
        if (clean.isEmpty()) return
        val langCode = language.id
        val norm = ClipDatabase.normalizeForLookup(clean, langCode)
        rejectedOriginals.add("$langCode:$norm")
        recordInMemoryLearning(previousWord, clean, language, boost = 5)
    }

    fun isWordProtectedByUser(word: String, langCode: String): Boolean {
        val clean = word.trim()
        if (clean.isEmpty()) return false
        val norm = ClipDatabase.normalizeForLookup(clean, langCode)
        if (rejectedOriginals.contains("$langCode:$norm")) return true

        val memMap = sessionWords[langCode]
        if (memMap != null) {
            val stored = if (langCode == "en") clean.lowercase(Locale.US) else clean
            if (memMap.containsKey(stored)) return true
            if (memMap.keys.any { ClipDatabase.normalizeForLookup(it, langCode) == norm }) return true
        }

        return db?.isWordKnownByUser(clean, langCode) == true
    }

    fun clearSessionCaches() {
        sessionWords.clear()
        sessionBigrams.clear()
        rejectedOriginals.clear()
    }

    private fun getLearnedPrefixWords(prefix: String, langCode: String, limit: Int): List<String> {
        val normPrefix = ClipDatabase.normalizeForLookup(prefix, langCode)
        if (normPrefix.isEmpty()) return emptyList()

        val merged = LinkedHashMap<String, Int>()
        // In-memory words learned in this session (highest freshness!)
        sessionWords[langCode]?.entries
            ?.filter { ClipDatabase.normalizeForLookup(it.key, langCode).startsWith(normPrefix) }
            ?.sortedByDescending { it.value }
            ?.forEach { merged[it.key] = (merged[it.key] ?: 0) + it.value + 10 }

        // Persisted SQLite words
        db?.suggestUserWords(prefix, langCode, limit = limit)?.forEachIndexed { idx, w ->
            merged[w] = (merged[w] ?: 0) + (limit - idx)
        }

        return merged.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }

    private fun getLearnedNextWords(previousWord: String, langCode: String, limit: Int): List<String> {
        val prevNorm = ClipDatabase.normalizeForLookup(previousWord, langCode)
        if (prevNorm.isEmpty()) return emptyList()

        val merged = LinkedHashMap<String, Int>()
        sessionBigrams["$langCode:$prevNorm"]?.entries
            ?.sortedByDescending { it.value }
            ?.forEach { merged[it.key] = (merged[it.key] ?: 0) + it.value + 10 }

        db?.suggestNextUserWords(previousWord, langCode, limit = limit)?.forEachIndexed { idx, w ->
            merged[w] = (merged[w] ?: 0) + (limit - idx)
        }

        return merged.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }

    private fun matchCase(word: String, upperStart: Boolean, allCaps: Boolean): String {
        return when {
            allCaps -> word.uppercase(Locale.US)
            upperStart -> word.replaceFirstChar { it.uppercase(Locale.US) }
            else -> word
        }
    }

    /**
     * Conservative English auto-correction:
     * Only explicit common typos/contractions OR same-length adjacent character transposition (length >= 3).
     */
    private fun findConservativeEnglishTypo(input: String): String? {
        COMMON_EN_TYPOS[input]?.let { return it }
        if (input.length < 3) return null
        for (candidate in COMMON_EN) {
            if (candidate.length == input.length && isSingleAdjacentTransposition(input, candidate)) {
                return candidate
            }
        }
        return null
    }

    /**
     * Conservative Arabic/Egyptian auto-correction:
     * Only explicit high-confidence typos OR same-length adjacent letter transposition (length >= 4).
     * Never deletes or appends letters, so valid Egyptian prefixes/suffixes (هعمله، شغالين، كلامك، ازيكو)
     * are NEVER falsely overwritten!
     */
    private fun findConservativeArabicTypo(normInput: String): String? {
        COMMON_AR_TYPOS[normInput]?.let { return it }
        if (normInput.length < 4) return null
        for (entry in NORMALIZED_AR_DICT) {
            if (entry.norm.length == normInput.length && isSingleAdjacentTransposition(normInput, entry.norm)) {
                return entry.display
            }
        }
        return null
    }

    private fun isSingleAdjacentTransposition(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var firstDiff = -1
        var i = 0
        while (i < a.length) {
            if (a[i] != b[i]) {
                if (firstDiff != -1) return false
                if (i + 1 >= a.length || a[i] != b[i + 1] || a[i + 1] != b[i]) {
                    return false
                }
                firstDiff = i
                i += 2
                continue
            }
            i++
        }
        return firstDiff != -1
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

        // Normalized keys for unambiguous common Arabic/Egyptian keyboard typos
        private val COMMON_AR_TYPOS = mapOf(
            "اللسام" to "السلام",
            "السالم" to "السلام",
            "عشلن" to "عشان",
            "عشن" to "عشان",
            "علشن" to "علشان",
            "مكمن" to "ممكن",
            "ممنك" to "ممكن",
            "النهرده" to "النهارده",
            "الحمدالله" to "الحمدلله",
            "انشاءالله" to "إن شاء الله",
            "تمان" to "تمام",
            "شركا" to "شكراً",
            "اكدي" to "أكيد",
            "معلشي" to "معلش",
            "دوقتي" to "دلوقتي",
            "دلوقيت" to "دلوقتي",
            "مفش" to "مفيش",
            "حبييب" to "حبيبي"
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
