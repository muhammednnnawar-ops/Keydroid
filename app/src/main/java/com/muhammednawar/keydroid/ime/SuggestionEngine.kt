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
 * 100% offline/local QuickType engine tailored for Egyptian Colloquial Arabic + English:
 * - Zero stubborn over-correction in Arabic (NO blind adjacent-letter swaps that ruin real words like عالم->عامل or علمت->عملت!)
 * - Persistent SQLite + in-memory rejection whitelist (once rejected or retyped, NEVER auto-corrected again!)
 * - Rich 700+ Egyptian Arabic + MSA vocabulary and 90+ Egyptian next-word bigram pairs
 * - Instant personal vocabulary & bigram learning prioritized above built-in lists
 */
class SuggestionEngine(private val db: ClipDatabase?) {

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

        // 1. User's explicit iOS Text Replacement shortcut always wins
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

        // Priority 3: Built-in bigram next-word matching current prefix (makes Egyptian phrases flow fast!)
        if (previousWord.isNotBlank()) {
            val prevNorm = ClipDatabase.normalizeForLookup(previousWord, langCode)
            val builtInMap = if (isAr) EGYPTIAN_AR_BIGRAMS else COMMON_EN_BIGRAMS
            builtInMap[prevNorm]?.forEach { nxt ->
                if (ClipDatabase.normalizeForLookup(nxt, langCode).startsWith(normInput)) {
                    candidates.add(if (isAr) nxt else matchCase(nxt, isUpperStart, isAllCaps))
                }
            }
        }

        // Priority 4: Rich Egyptian Arabic or English dictionary
        if (isAr) {
            // Exact normalized match with better spelling/hamza first (suggestion only, NOT forced!)
            for (entry in NORMALIZED_AR_DICT) {
                if (entry.norm == normInput && entry.display != word) {
                    candidates.add(entry.display)
                }
            }
            for (entry in NORMALIZED_AR_DICT) {
                if (entry.norm.startsWith(normInput) && entry.norm != normInput) {
                    candidates.add(entry.display)
                    if (candidates.size >= 8) break
                }
            }
        } else {
            for (dictWord in COMMON_EN) {
                if (dictWord.startsWith(normInput) && dictWord != normInput) {
                    candidates.add(matchCase(dictWord, isUpperStart, isAllCaps))
                    if (candidates.size >= 8) break
                }
            }
        }

        // Ultra-safe Apple-style auto-correction:
        // NEVER auto-correct ANY word the user has previously typed, kept, or rejected!
        // In Arabic: ONLY unambiguous explicit typos in COMMON_AR_TYPOS (ZERO blind letter-swaps!)
        var autoCorrection: String? = null
        if (enableAutoCorrect && normInput.length >= 2 && !isWordProtectedByUser(word, langCode)) {
            if (isAr) {
                val fix = COMMON_AR_TYPOS[normInput]
                if (fix != null && fix != word) {
                    autoCorrection = fix
                }
            } else {
                if (normInput !in COMMON_EN_SET) {
                    val fix = COMMON_EN_TYPOS[normInput]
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

    fun persistRejection(
        originalWord: String,
        previousWord: String,
        language: KeyboardPrefs.KeyboardLanguage
    ) {
        val clean = originalWord.trim()
        if (clean.isEmpty()) return
        val langCode = language.id
        db?.markWordRejectedFromAutocorrect(clean, langCode)
        if (clean.length >= 2 && !clean.contains(' ')) {
            db?.learnWord(clean, langCode, boost = 5)
            if (previousWord.isNotBlank()) {
                db?.learnBigram(previousWord, clean, langCode)
            }
        }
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
        sessionWords[langCode]?.entries
            ?.filter { ClipDatabase.normalizeForLookup(it.key, langCode).startsWith(normPrefix) }
            ?.sortedByDescending { it.value }
            ?.forEach { merged[it.key] = (merged[it.key] ?: 0) + it.value + 10 }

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

    private data class ArEntry(val display: String, val norm: String)

    companion object {
        // Strictly unambiguous English contractions & typos ONLY
        private val COMMON_EN_TYPOS = mapOf(
            "teh" to "the", "hte" to "the", "adn" to "and", "taht" to "that",
            "wiht" to "with", "waht" to "what", "thsi" to "this",
            "dont" to "don't", "cant" to "can't", "wont" to "won't",
            "im" to "I'm", "ive" to "I've", "ill" to "I'll", "id" to "I'd",
            "youre" to "you're", "theyre" to "they're", "didnt" to "didn't",
            "doesnt" to "doesn't", "isnt" to "isn't", "wasnt" to "wasn't",
            "havent" to "haven't", "couldnt" to "couldn't", "wouldnt" to "wouldn't",
            "shouldnt" to "shouldn't", "recieve" to "receive", "definately" to "definitely",
            "seperate" to "separate", "becuase" to "because", "freind" to "friend",
            "thier" to "their", "occured" to "occurred", "untill" to "until"
        )

        // Strictly unambiguous impossible-word Arabic typos ONLY (never real words!)
        private val COMMON_AR_TYPOS = mapOf(
            "اللسام" to "السلام",
            "السالم" to "السلام",
            "عشلن" to "عشان",
            "علشن" to "علشان",
            "مكمن" to "ممكن",
            "ممنك" to "ممكن",
            "النهرده" to "النهارده",
            "الحمدالله" to "الحمدلله",
            "انشاءالله" to "إن شاء الله",
            "شركا" to "شكراً",
            "اكدي" to "أكيد",
            "دوقتي" to "دلوقتي",
            "دلوقيت" to "دلوقتي",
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
            "keyboard", "clipboard", "android", "download", "share", "copy", "paste", "search", "settings", "password",
            "where", "really", "actually", "maybe", "always", "never", "still", "already", "before", "between",
            "around", "through", "something", "nothing", "everything", "everyone", "someone", "anyone", "please", "welcome",
            "brother", "friend", "family", "money", "price", "order", "number", "account", "video", "photo",
            "link", "whatsapp", "instagram", "youtube", "telegram", "facebook", "google", "play", "store", "version"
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
         * Comprehensive Egyptian Colloquial Arabic (عامية مصرية) + Modern Arabic everyday dictionary (~650+ words).
         */
        private val COMMON_EGYPTIAN_AR = listOf(
            // التحيات والمجاملات المصرية
            "إزيك", "إزيكم", "إزيكو", "عامل", "عاملة", "عاملين", "إيه", "أخبارك", "أخباركم", "الأخبار",
            "الحمدلله", "الحمد", "لله", "تمام", "بخير", "كويس", "كويسة", "كويسين", "مبسوط", "مبسوطة",
            "السلام", "عليكم", "ورحمة", "الله", "وبركاته", "صباح", "الخير", "الفل", "الورد", "النور",
            "العسل", "الياسمين", "مساء", "أهلاً", "وسهلاً", "نورت", "نورتنا", "منور", "وحشتني", "وحشني",
            "وحشتوني", "حبيبي", "حبيبتي", "يا", "باشا", "صاحبي", "أخويا", "ياخويا", "أختي", "كبير",
            "معلم", "غالي", "فندم", "أستاذ", "دكتور", "مهندس", "تسلم", "تسلملي", "إيدك", "إيديك",
            "ربنا", "يخليك", "يبارك", "فيك", "يكرمك", "يعينك", "يشفيك", "يرزقك", "يحفظك", "يوفقك",
            "شكراً", "جزيلاً", "العفو", "عفواً", "ولا", "يهمك", "معلش", "آسف", "حقك", "عليا",
            "مبروك", "ألف", "سلامة", "سلامتك", "بالتوفيق", "موفق", "عقبال", "كل", "سنة", "وأنت",
            "طيب", "طيبة", "طيبين", "رمضان", "كريم", "عيد", "سعيد", "جمعة", "مباركة", "ماشاء",
            "تبارك", "سبحان", "استغفر", "حسبي", "ونعم", "الوكيل", "توكلنا", "بسم", "الرحمن", "الرحيم",

            // أفعال العامية المصرية بكل تصريفاتها (بـ / هـ / مـ)
            "عايز", "عاوز", "عايزة", "عايزين", "عاوزين", "محتاج", "محتاجة", "محتاجين", "ممكن", "ينفع",
            "مينفعش", "لازم", "المفروض", "مش", "مفيش", "مافيش", "عندي", "عندك", "عنده", "عندها",
            "عندنا", "عندكم", "معايا", "معاك", "معاه", "معاها", "معانا", "معاكم", "فيها", "فيه",
            "فاهم", "فاهمة", "فاهمين", "عارف", "عارفة", "عارفين", "شايف", "شايفة", "حاسس", "حاسة",
            "فاكر", "فاكرة", "ناسي", "ناسية", "مستني", "مستنيك", "مستنيين", "جاي", "جاية", "جايين",
            "رايح", "رايحة", "رايحين", "نازل", "نازلة", "طالع", "طالعة", "قاعد", "قاعدة", "قاعدين",
            "واقف", "واقفة", "شغال", "شغالة", "شغالين", "فاضي", "فاضية", "مشغول", "مشغولة", "تعبان",
            "تعبانة", "نايم", "نايمة", "صاحي", "صاحية", "موجود", "موجودة", "مخلص", "مخلصة", "متأخر",
            "خلصت", "خلصنا", "بخلص", "هخلص", "يخلص", "عملت", "عملنا", "عملته", "بعمل", "هعمل",
            "هعمله", "تعمل", "يعمل", "نعمل", "روحت", "بروح", "هروح", "نروح", "تروح", "يروح",
            "جيت", "جينا", "هاجي", "تيجي", "يجي", "جبت", "جبتلك", "هجيب", "تجيب", "يجيب",
            "بعت", "بعتلك", "بعته", "هبعت", "هبعتلك", "ابعت", "ابعتلي", "ابعته", "يبعت", "نبعت",
            "كلمت", "كلمتك", "كلمني", "هكلمك", "هكلمه", "اكلمك", "نتكلم", "بتكلم", "بيتكلم", "اتكلم",
            "شوف", "شوفي", "شوفت", "شوفته", "هشوف", "بشوف", "نشوف", "تشوف", "يشوف", "اشوف",
            "قول", "قولي", "قولت", "قولتلك", "قولتله", "هقولك", "بقولك", "تقول", "يقول", "نقول",
            "استنى", "استني", "استناني", "تعالى", "تعالي", "تعالوا", "روح", "روحي", "هات", "هاتي",
            "خد", "خدي", "خدت", "هاخد", "سيب", "سيبه", "سيبك", "اتصل", "اتصلت", "رن", "رنيت",
            "افتح", "فتحت", "اقفل", "قفلت", "امسح", "مسحت", "انسخ", "نسخت", "نزّل", "نزلت",
            "ثبّت", "ثبت", "جرّب", "جربت", "بجرب", "هجرب", "بحاول", "حاول", "حاولت", "ظبط",
            "مظبوط", "مظبوطة", "هظبط", "ظبطت", "اتظبط", "بكتب", "كتبت", "هكتب", "بقرأ", "قرأت",
            "بدور", "دورت", "لقيت", "ملقتش", "قدرت", "مقدرتش", "هقدر", "تقدر", "نقدر", "نسيت",
            "فهمت", "مفهمتش", "عرفت", "معرفتش", "هعرف", "وصلت", "وصلنا", "هوصل", "توصل", "يوصل",
            "سألت", "بسأل", "هسأل", "أسألك", "دفعت", "هدفع", "اشتريت", "هشتري", "بعت", "أكلت",
            "هاكل", "شربت", "هشرب", "نمت", "هنام", "صحيت", "هصحى", "خرجت", "هخرج", "رجعت",
            "هرجع", "استلمت", "هستلم", "حجزت", "هحجز", "بعتذر", "اتأخرت", "متزعلش", "متقلقش", "ماتقلقش",

            // الروابط والظروف والتعبيرات اليومية المصرية
            "عشان", "علشان", "بس", "يعني", "طب", "طيب", "ماشي", "حاضر", "أوكي", "أوك",
            "يلا", "بينا", "دلوقتي", "النهارده", "بكرة", "امبارح", "أول", "تاني", "بعدين", "قبل",
            "بعد", "شوية", "ثانية", "دقيقة", "دقايق", "ساعة", "ساعات", "يوم", "أيام", "أسبوع",
            "شهر", "سنة", "سنين", "كتير", "قوي", "اوي", "جداً", "خالص", "فعلاً", "بجد",
            "والله", "العظيم", "بصراحة", "أكيد", "طبعاً", "صح", "غلط", "كده", "كدا", "زي",
            "إزاي", "ليه", "فين", "إمتى", "مين", "كام", "بكام", "كمان", "برضو", "برضه",
            "أصلاً", "عموماً", "المهم", "بص", "بصي", "اسمع", "تخيل", "تصدق", "حصل", "بيحصل",
            "هيحصل", "مشكلة", "مشاكل", "موضوع", "الموضوع", "حاجة", "حاجات", "كله", "كلها", "كلهم",
            "لسه", "خلاص", "أخيراً", "تقريباً", "غالباً", "مبدئياً", "حرفياً", "بالظبط", "فعلياً", "عادي",
            "طبيعي", "غريب", "عجيب", "صعب", "سهل", "بسيط", "بسيطة", "واضح", "واضحة", "مهم",
            "مهمة", "ضروري", "مستعجل", "سريع", "بطيء", "خفيف", "تقيل", "قريب", "بعيد", "بدري",
            "متأخر", "كبير", "كبيرة", "صغير", "صغيرة", "جديد", "جديدة", "قديم", "قديمة", "حلو",
            "حلوة", "جميل", "جميلة", "رائع", "ممتاز", "جامد", "جامدة", "تحفة", "روعة", "فظيع",
            "وحش", "وحشة", "غالي", "رخيص", "نضيف", "جاهز", "جاهزة", "جاهزين", "تم", "تماماً",

            // الحياة اليومية، الشغل، التكنولوجيا، المواصلات، الفلوس
            "شغل", "الشغل", "البيت", "الشارع", "المشوار", "الطريق", "العربية", "أوبر", "مترو", "موقف",
            "الجامعة", "الكلية", "المدرسة", "الامتحان", "المذاكرة", "المحاضرة", "الدرس", "الكورس", "الشركة", "المكتب",
            "المحل", "العيادة", "المستشفى", "الصيدلية", "السوبرماركت", "المطعم", "الكافيه", "القهوة", "الشاي", "الأكل",
            "الغدا", "العشا", "الفطار", "مية", "عصير", "الطلب", "أوردر", "دليفري", "شحن", "الشحن",
            "الموبايل", "التليفون", "الشاحن", "البطارية", "النت", "الواي فاي", "الباقة", "الشبكة", "الراوتر", "اللابتوب",
            "الكمبيوتر", "الشاشة", "السماعة", "المايك", "الكاميرا", "الباسورد", "الحساب", "الأكونت", "الإيميل", "الرقم",
            "الفلوس", "المرتب", "السعر", "التكلفة", "الخصم", "العرض", "الكارت", "الفيزا", "التحويل", "فودافون",
            "كاش", "إنستاباي", "بنك", "البنك", "فاتورة", "إيصال", "عنوان", "العنوان", "لوكيشن", "المكان",
            "واتساب", "تليجرام", "انستا", "انستجرام", "فيسبوك", "يوتيوب", "تيك توك", "تويتر", "جوجل", "بلاي",
            "ستور", "فيديو", "فيديوهات", "ريلز", "ستوري", "بوست", "كومنت", "لايك", "شير", "فولو",
            "صورة", "صور", "سكرين", "ملف", "لينك", "رابط", "رسالة", "رسايل", "مكالمة", "فويس",
            "كيبورد", "الكيبورد", "الحافظة", "الكليببورد", "تحديث", "أبديت", "نسخة", "تطبيق", "برنامج", "ميزة",
            "إعدادات", "الإعدادات", "مشاركة", "تصدير", "استيراد", "حفظ", "مسح", "تعديل", "إضافة", "بحث",
            "إرسال", "مشروع", "المشروع", "تاسك", "ميتنج", "اجتماع", "عميل", "العميل", "مدير", "المدير",
            "كود", "سيرفر", "موقع", "تطوير", "تصميم", "فكرة", "الفكرة", "خطة", "الخطة", "نتيجة",

            // الأسرة والأشخاص والضمائر والكلمات العربية الأساسية
            "ماما", "بابا", "أمي", "أبويا", "أخواتي", "عمي", "خالي", "تيتة", "جدو", "العيال",
            "البيت", "الناس", "الشباب", "البنات", "الصحبة", "الصحاب", "زميلي", "صديقي", "جاري", "الراجل",
            "في", "من", "على", "إلى", "عن", "مع", "عند", "بين", "تحت", "فوق",
            "جوا", "برا", "قدام", "ورا", "جنب", "حوالين", "لحد", "غير", "بدون", "من غير",
            "هذا", "هذه", "ذلك", "تلك", "التي", "الذي", "اللي", "ده", "دي", "دول",
            "كان", "كانت", "كانوا", "يكون", "هيكون", "بقى", "بقت", "بقوا", "يبقى", "هيبقى",
            "لا", "لأ", "ما", "نعم", "أيوة", "أيوه", "آه", "أنا", "أنت", "إنت",
            "إنتي", "إحنا", "إنتو", "هم", "هما", "هو", "هي", "إن", "أن", "لو",
            "لما", "وقت", "الوقت", "ساعة", "كلام", "كلامك", "كلمة", "الكلمة", "اسم", "اسمه",
            "عالم", "علمت", "قبل", "قلب", "قلبي", "عين", "عيني", "إيد", "رأس", "وش",
            "دماغ", "نفس", "نفسي", "نفسك", "بعض", "كلنا", "حد", "محدش", "كل واحد", "أي حد"
        )

        private val NORMALIZED_AR_DICT: List<ArEntry> = COMMON_EGYPTIAN_AR
            .distinct()
            .map { ArEntry(it, ClipDatabase.normalizeArabic(it)) }

        private val EGYPTIAN_AR_BIGRAMS: Map<String, List<String>> = mapOf(
            "السلام" to listOf("عليكم", "عليك"),
            "عليكم" to listOf("ورحمة", "يا", "إزيك"),
            "ورحمه" to listOf("الله"),
            "الله" to listOf("وبركاته", "يخليك", "يسلمك"),
            "صباح" to listOf("الخير", "الفل", "الورد"),
            "مساء" to listOf("الخير", "الفل", "النور"),
            "عامل" to listOf("إيه", "شغل", "حاجة"),
            "عامله" to listOf("إيه", "أخبارك", "النهارده"),
            "عاملين" to listOf("إيه", "أخباركم", "النهارده"),
            "ازيك" to listOf("عامل", "يا", "أخبارك"),
            "ازيكم" to listOf("عاملين", "أخباركم", "يا"),
            "اخبارك" to listOf("إيه", "يا", "عامل"),
            "يا" to listOf("باشا", "حبيبي", "صاحبي"),
            "ان" to listOf("شاء", "الموضوع", "شاء الله"),
            "شاء" to listOf("الله"),
            "الحمد" to listOf("لله"),
            "الحمدلله" to listOf("تمام", "بخير", "يا"),
            "ربنا" to listOf("يخليك", "يبارك", "يكرمك"),
            "يبارك" to listOf("فيك", "لك", "يا"),
            "ولا" to listOf("يهمك", "حاجة", "إيه"),
            "مش" to listOf("عارف", "مشكلة", "قادر"),
            "مفيش" to listOf("مشكلة", "حاجة", "جديد"),
            "عايز" to listOf("أقولك", "إيه", "حاجة"),
            "عاوز" to listOf("أقولك", "إيه", "حاجة"),
            "عايزه" to listOf("أقولك", "إيه", "حاجة"),
            "محتاج" to listOf("حاجة", "مساعدة", "أكلمك"),
            "كل" to listOf("سنة", "حاجة", "يوم"),
            "سنه" to listOf("وأنت", "وأنتم", "جديدة"),
            "وانت" to listOf("طيب", "بخير", "كمان"),
            "تحت" to listOf("أمرك", "البيت", "الشغل"),
            "علي" to listOf("طول", "خير", "فكرة"),
            "بعد" to listOf("إذنك", "شوية", "كده"),
            "قبل" to listOf("كده", "ما", "شوية"),
            "لو" to listOf("سمحت", "ممكن", "ينفع"),
            "في" to listOf("البيت", "الشغل", "إيه"),
            "من" to listOf("غير", "شوية", "فضلك"),
            "الف" to listOf("مبروك", "سلامة", "شكر"),
            "تسلم" to listOf("إيدك", "يا", "حبيبي"),
            "حقك" to listOf("عليا", "يا"),
            "بص" to listOf("يا", "كده", "دلوقتي"),
            "يلا" to listOf("بينا", "يا", "دلوقتي"),
            "تمام" to listOf("يا", "قوي", "جداً"),
            "شكرا" to listOf("جزيلاً", "يا", "قوي"),
            "ممكن" to listOf("تبعتلي", "سؤال", "نتكلم"),
            "هبعتلك" to listOf("دلوقتي", "اللينك", "الصورة"),
            "ابعتلي" to listOf("الرقم", "اللينك", "العنوان"),
            "هكلمك" to listOf("دلوقتي", "بعدين", "لما"),
            "كلمني" to listOf("لما", "دلوقتي", "على"),
            "انا" to listOf("جاي", "في", "عايز"),
            "احنا" to listOf("في", "لسه", "محتاجين"),
            "انت" to listOf("فين", "عامل", "فاضي"),
            "انتي" to listOf("فين", "عاملة", "فاضية"),
            "لسه" to listOf("شوية", "بدري", "مخلصتش"),
            "خلاص" to listOf("ماشي", "تمام", "يا"),
            "ماشي" to listOf("يا", "تمام", "حاضر"),
            "طيب" to listOf("ماشي", "يا", "تمام"),
            "طب" to listOf("إيه", "تمام", "قولي"),
            "عشان" to listOf("كده", "أنا", "نخلص"),
            "والله" to listOf("العظيم", "يا", "بجد"),
            "بجد" to listOf("والله", "تحفة", "حلو"),
            "فودافون" to listOf("كاش"),
            "سكرين" to listOf("شوت"),
            "واي" to listOf("فاي"),
            "تيك" to listOf("توك"),
            "ماشاء" to listOf("الله"),
            "سبحان" to listOf("الله"),
            "استغفر" to listOf("الله"),
            "بسم" to listOf("الله"),
            "جمعه" to listOf("مباركة"),
            "رمضان" to listOf("كريم"),
            "عيد" to listOf("سعيد", "مبارك"),
            "اهلا" to listOf("وسهلاً", "بيك", "يا"),
            "معلش" to listOf("يا", "والله", "اتأخرت"),
            "متقلقش" to listOf("خالص", "يا", "إن"),
            "كويس" to listOf("قوي", "جداً", "الحمدلله"),
            "حلو" to listOf("قوي", "جداً", "والله"),
            "حلوه" to listOf("قوي", "جداً", "والله"),
            "جامد" to listOf("قوي", "جداً", "والله")
        )
    }
}
