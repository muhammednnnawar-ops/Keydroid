package com.muhammednawar.keydroid.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.MessageDigest
import java.util.Locale

class ClipDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_CLIPS (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_CONTENT TEXT NOT NULL,
                $COL_HASH TEXT NOT NULL,
                $COL_CATEGORY TEXT NOT NULL,
                $COL_PINNED INTEGER NOT NULL DEFAULT 0,
                $COL_CREATED_AT INTEGER NOT NULL,
                $COL_UPDATED_AT INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_clips_sort ON $TABLE_CLIPS ($COL_PINNED DESC, $COL_UPDATED_AT DESC)")
        db.execSQL("CREATE INDEX idx_clips_cat_sort ON $TABLE_CLIPS ($COL_CATEGORY, $COL_PINNED DESC, $COL_UPDATED_AT DESC)")
        db.execSQL("CREATE INDEX idx_clips_hash ON $TABLE_CLIPS ($COL_HASH)")

        db.execSQL(
            """
            CREATE TABLE $TABLE_REPLACEMENTS (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_SHORTCUT TEXT NOT NULL UNIQUE,
                $COL_PHRASE TEXT NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE $TABLE_USER_WORDS (
                $COL_WORD TEXT PRIMARY KEY,
                $COL_NORM_WORD TEXT NOT NULL DEFAULT '',
                $COL_LANG TEXT NOT NULL,
                $COL_FREQ INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_user_words_lang_freq ON $TABLE_USER_WORDS ($COL_LANG, $COL_FREQ DESC)")
        db.execSQL("CREATE INDEX idx_user_words_norm ON $TABLE_USER_WORDS ($COL_LANG, $COL_NORM_WORD)")

        createBigramsTable(db)
        createRejectedTable(db)

        // Seed classic iOS default Text Replacements
        seedReplacement(db, "omw", "On my way!")
        seedReplacement(db, "سل", "السلام عليكم ورحمة الله وبركاته")
        seedReplacement(db, "جزاك", "جزاك الله خيراً")
    }

    private fun createBigramsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_USER_BIGRAMS (
                $COL_PREV_WORD TEXT NOT NULL,
                $COL_NEXT_WORD TEXT NOT NULL,
                $COL_LANG TEXT NOT NULL,
                $COL_FREQ INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY ($COL_PREV_WORD, $COL_NEXT_WORD, $COL_LANG)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_bigrams_lookup ON $TABLE_USER_BIGRAMS ($COL_LANG, $COL_PREV_WORD, $COL_FREQ DESC)")
    }

    private fun createRejectedTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_REJECTED_WORDS (
                $COL_NORM_WORD TEXT NOT NULL,
                $COL_LANG TEXT NOT NULL,
                PRIMARY KEY ($COL_NORM_WORD, $COL_LANG)
            )
            """.trimIndent()
        )
    }

    private fun seedReplacement(db: SQLiteDatabase, shortcut: String, phrase: String) {
        val cv = ContentValues().apply {
            put(COL_SHORTCUT, shortcut)
            put(COL_PHRASE, phrase)
        }
        db.insertWithOnConflict(TABLE_REPLACEMENTS, null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Non-destructive migrations: NEVER touches clips or text_replacements!
        if (oldVersion < 2) {
            runCatching {
                db.execSQL("ALTER TABLE $TABLE_USER_WORDS ADD COLUMN $COL_NORM_WORD TEXT NOT NULL DEFAULT ''")
            }
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_user_words_norm ON $TABLE_USER_WORDS ($COL_LANG, $COL_NORM_WORD)")
            createBigramsTable(db)

            db.query(TABLE_USER_WORDS, arrayOf(COL_WORD, COL_LANG), null, null, null, null, null).use { c ->
                while (c.moveToNext()) {
                    val word = c.getString(0)
                    val lang = c.getString(1)
                    val norm = normalizeForLookup(word, lang)
                    val cv = ContentValues().apply { put(COL_NORM_WORD, norm) }
                    db.update(TABLE_USER_WORDS, cv, "$COL_WORD = ?", arrayOf(word))
                }
            }
        }
        if (oldVersion < 3) {
            createRejectedTable(db)
        }
    }

    // ==================== CLIPS ====================

    @Synchronized
    fun insertOrBump(rawContent: String, deduplicate: Boolean): Boolean {
        val content = rawContent.trim()
        if (content.isEmpty()) return false

        val now = System.currentTimeMillis()
        val hash = sha256(content)
        val category = ClipClassifier.classify(content).id
        val db = writableDatabase

        if (deduplicate) {
            db.query(
                TABLE_CLIPS,
                arrayOf(COL_ID),
                "$COL_HASH = ?",
                arrayOf(hash),
                null,
                null,
                "$COL_UPDATED_AT DESC",
                "1"
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    val existingId = cursor.getLong(0)
                    val values = ContentValues().apply {
                        put(COL_UPDATED_AT, now)
                        put(COL_CATEGORY, category)
                    }
                    db.update(TABLE_CLIPS, values, "$COL_ID = ?", arrayOf(existingId.toString()))
                    return true
                }
            }
        } else {
            db.query(
                TABLE_CLIPS,
                arrayOf(COL_HASH, COL_UPDATED_AT),
                null,
                null,
                null,
                null,
                "$COL_UPDATED_AT DESC",
                "1"
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    val lastHash = cursor.getString(0)
                    val lastTime = cursor.getLong(1)
                    if (lastHash == hash && (now - lastTime) < 2000L) {
                        return false
                    }
                }
            }
        }

        val values = ContentValues().apply {
            put(COL_CONTENT, content)
            put(COL_HASH, hash)
            put(COL_CATEGORY, category)
            put(COL_PINNED, 0)
            put(COL_CREATED_AT, now)
            put(COL_UPDATED_AT, now)
        }
        return db.insert(TABLE_CLIPS, null, values) != -1L
    }

    @Synchronized
    fun importItems(items: List<ClipItem>): Int {
        if (items.isEmpty()) return 0
        val db = writableDatabase
        var inserted = 0
        db.beginTransaction()
        try {
            for (item in items) {
                val content = item.content.trim()
                if (content.isEmpty()) continue
                val hash = sha256(content)

                val exists = db.query(
                    TABLE_CLIPS,
                    arrayOf(COL_ID),
                    "$COL_HASH = ?",
                    arrayOf(hash),
                    null,
                    null,
                    null,
                    "1"
                ).use { it.moveToFirst() }

                if (!exists) {
                    val values = ContentValues().apply {
                        put(COL_CONTENT, content)
                        put(COL_HASH, hash)
                        put(COL_CATEGORY, ClipClassifier.classify(content).id)
                        put(COL_PINNED, if (item.pinned) 1 else 0)
                        put(COL_CREATED_AT, item.createdAt)
                        put(COL_UPDATED_AT, item.updatedAt)
                    }
                    if (db.insert(TABLE_CLIPS, null, values) != -1L) {
                        inserted++
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return inserted
    }

    fun query(
        category: ClipCategory,
        searchQuery: String,
        limit: Int,
        offset: Int
    ): List<ClipItem> {
        val db = readableDatabase
        val whereParts = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (category != ClipCategory.ALL) {
            whereParts.add("$COL_CATEGORY = ?")
            args.add(category.id)
        }

        val trimmedSearch = searchQuery.trim()
        if (trimmedSearch.isNotEmpty()) {
            whereParts.add("$COL_CONTENT LIKE ? ESCAPE '\\'")
            val escaped = trimmedSearch
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")
            args.add("%$escaped%")
        }

        val whereClause = if (whereParts.isEmpty()) null else whereParts.joinToString(" AND ")
        val result = ArrayList<ClipItem>(limit)

        db.query(
            TABLE_CLIPS,
            PROJECTION,
            whereClause,
            if (args.isEmpty()) null else args.toTypedArray(),
            null,
            null,
            "$COL_PINNED DESC, $COL_UPDATED_AT DESC",
            "$offset,$limit"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.toClipItem())
            }
        }
        return result
    }

    fun forEachClip(category: ClipCategory, onItem: (ClipItem) -> Unit): Int {
        val db = readableDatabase
        val where = if (category == ClipCategory.ALL) null else "$COL_CATEGORY = ?"
        val args = if (category == ClipCategory.ALL) null else arrayOf(category.id)
        var count = 0

        db.query(
            TABLE_CLIPS,
            PROJECTION,
            where,
            args,
            null,
            null,
            "$COL_PINNED DESC, $COL_UPDATED_AT DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                onItem(cursor.toClipItem())
                count++
            }
        }
        return count
    }

    fun getCategoryCounts(): Map<ClipCategory, Int> {
        val counts = LinkedHashMap<ClipCategory, Int>()
        val db = readableDatabase
        var total = 0
        db.rawQuery(
            "SELECT $COL_CATEGORY, COUNT(*) FROM $TABLE_CLIPS GROUP BY $COL_CATEGORY",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val cat = ClipCategory.fromId(cursor.getString(0))
                val c = cursor.getInt(1)
                counts[cat] = (counts[cat] ?: 0) + c
                total += c
            }
        }
        counts[ClipCategory.ALL] = total
        return counts
    }

    @Synchronized
    fun togglePin(id: Long): Boolean {
        val db = writableDatabase
        db.execSQL(
            "UPDATE $TABLE_CLIPS SET $COL_PINNED = CASE WHEN $COL_PINNED = 1 THEN 0 ELSE 1 END WHERE $COL_ID = ?",
            arrayOf<Any>(id)
        )
        return true
    }

    @Synchronized
    fun delete(id: Long) {
        writableDatabase.delete(TABLE_CLIPS, "$COL_ID = ?", arrayOf(id.toString()))
    }

    @Synchronized
    fun clearCategory(category: ClipCategory) {
        if (category == ClipCategory.ALL) {
            writableDatabase.delete(TABLE_CLIPS, null, null)
        } else {
            writableDatabase.delete(TABLE_CLIPS, "$COL_CATEGORY = ?", arrayOf(category.id))
        }
    }

    @Synchronized
    fun reclassifyAll(): Int {
        val db = writableDatabase
        var updated = 0
        db.beginTransaction()
        try {
            db.query(TABLE_CLIPS, arrayOf(COL_ID, COL_CONTENT, COL_CATEGORY), null, null, null, null, null)
                .use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val content = cursor.getString(1)
                        val oldCat = cursor.getString(2)
                        val newCat = ClipClassifier.classify(content).id
                        if (newCat != oldCat) {
                            val cv = ContentValues().apply { put(COL_CATEGORY, newCat) }
                            db.update(TABLE_CLIPS, cv, "$COL_ID = ?", arrayOf(id.toString()))
                            updated++
                        }
                    }
                }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return updated
    }

    // ==================== TEXT REPLACEMENTS ====================

    fun getAllReplacements(): List<TextReplacementItem> {
        val list = ArrayList<TextReplacementItem>()
        readableDatabase.query(
            TABLE_REPLACEMENTS,
            arrayOf(COL_ID, COL_SHORTCUT, COL_PHRASE),
            null,
            null,
            null,
            null,
            "$COL_SHORTCUT COLLATE NOCASE ASC"
        ).use { c ->
            while (c.moveToNext()) {
                list.add(TextReplacementItem(c.getLong(0), c.getString(1), c.getString(2)))
            }
        }
        return list
    }

    fun findReplacementForShortcut(shortcut: String): String? {
        val key = shortcut.trim()
        if (key.isEmpty()) return null
        readableDatabase.query(
            TABLE_REPLACEMENTS,
            arrayOf(COL_PHRASE),
            "$COL_SHORTCUT = ? COLLATE NOCASE",
            arrayOf(key),
            null,
            null,
            null,
            "1"
        ).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    @Synchronized
    fun upsertReplacement(shortcut: String, phrase: String, existingId: Long? = null): Boolean {
        val cleanShortcut = shortcut.trim()
        val cleanPhrase = phrase.trim()
        if (cleanShortcut.isEmpty() || cleanPhrase.isEmpty()) return false
        val cv = ContentValues().apply {
            put(COL_SHORTCUT, cleanShortcut)
            put(COL_PHRASE, cleanPhrase)
        }
        return if (existingId != null && existingId > 0) {
            writableDatabase.update(TABLE_REPLACEMENTS, cv, "$COL_ID = ?", arrayOf(existingId.toString())) > 0
        } else {
            writableDatabase.insertWithOnConflict(
                TABLE_REPLACEMENTS,
                null,
                cv,
                SQLiteDatabase.CONFLICT_REPLACE
            ) != -1L
        }
    }

    @Synchronized
    fun deleteReplacement(id: Long) {
        writableDatabase.delete(TABLE_REPLACEMENTS, "$COL_ID = ?", arrayOf(id.toString()))
    }

    // ==================== PERSONAL LEARNING (API-26 SAFE, ZERO UPSERT SYNTAX ISSUES) ====================

    @Synchronized
    fun learnWord(word: String, lang: String, boost: Int = 1) {
        val clean = word.trim()
        if (clean.length < 2 || clean.length > 32) return
        val stored = if (lang == "en") clean.lowercase(Locale.US) else clean
        val norm = normalizeForLookup(stored, lang)
        val delta = boost.coerceAtLeast(1)
        val db = writableDatabase

        var currentFreq = -1
        db.query(
            TABLE_USER_WORDS,
            arrayOf(COL_FREQ),
            "$COL_WORD = ?",
            arrayOf(stored),
            null,
            null,
            null,
            "1"
        ).use { c ->
            if (c.moveToFirst()) currentFreq = c.getInt(0)
        }

        if (currentFreq >= 0) {
            val cv = ContentValues().apply {
                put(COL_NORM_WORD, norm)
                put(COL_FREQ, currentFreq + delta)
            }
            db.update(TABLE_USER_WORDS, cv, "$COL_WORD = ?", arrayOf(stored))
        } else {
            val cv = ContentValues().apply {
                put(COL_WORD, stored)
                put(COL_NORM_WORD, norm)
                put(COL_LANG, lang)
                put(COL_FREQ, delta)
            }
            db.insertWithOnConflict(TABLE_USER_WORDS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    @Synchronized
    fun markWordRejectedFromAutocorrect(word: String, lang: String) {
        val norm = normalizeForLookup(word, lang)
        if (norm.isEmpty()) return
        val cv = ContentValues().apply {
            put(COL_NORM_WORD, norm)
            put(COL_LANG, lang)
        }
        writableDatabase.insertWithOnConflict(
            TABLE_REJECTED_WORDS,
            null,
            cv,
            SQLiteDatabase.CONFLICT_IGNORE
        )
    }

    fun isWordKnownByUser(word: String, lang: String): Boolean {
        val clean = word.trim()
        if (clean.isEmpty()) return false
        val stored = if (lang == "en") clean.lowercase(Locale.US) else clean
        val norm = normalizeForLookup(stored, lang)

        val rejected = readableDatabase.query(
            TABLE_REJECTED_WORDS,
            arrayOf(COL_NORM_WORD),
            "$COL_LANG = ? AND $COL_NORM_WORD = ?",
            arrayOf(lang, norm),
            null,
            null,
            null,
            "1"
        ).use { it.moveToFirst() }
        if (rejected) return true

        return readableDatabase.query(
            TABLE_USER_WORDS,
            arrayOf(COL_WORD),
            "$COL_LANG = ? AND ($COL_WORD = ? OR $COL_NORM_WORD = ?)",
            arrayOf(lang, stored, norm),
            null,
            null,
            null,
            "1"
        ).use { it.moveToFirst() }
    }

    @Synchronized
    fun learnBigram(previousWord: String, nextWord: String, lang: String) {
        val prevClean = previousWord.trim()
        val nextClean = nextWord.trim()
        if (prevClean.isEmpty() || nextClean.length < 2 || nextClean.length > 32) return
        val prevNorm = normalizeForLookup(prevClean, lang)
        val storedNext = if (lang == "en") nextClean.lowercase(Locale.US) else nextClean
        if (prevNorm.isEmpty()) return

        val db = writableDatabase
        var currentFreq = -1
        db.query(
            TABLE_USER_BIGRAMS,
            arrayOf(COL_FREQ),
            "$COL_PREV_WORD = ? AND $COL_NEXT_WORD = ? AND $COL_LANG = ?",
            arrayOf(prevNorm, storedNext, lang),
            null,
            null,
            null,
            "1"
        ).use { c ->
            if (c.moveToFirst()) currentFreq = c.getInt(0)
        }

        if (currentFreq >= 0) {
            val cv = ContentValues().apply { put(COL_FREQ, currentFreq + 1) }
            db.update(
                TABLE_USER_BIGRAMS,
                cv,
                "$COL_PREV_WORD = ? AND $COL_NEXT_WORD = ? AND $COL_LANG = ?",
                arrayOf(prevNorm, storedNext, lang)
            )
        } else {
            val cv = ContentValues().apply {
                put(COL_PREV_WORD, prevNorm)
                put(COL_NEXT_WORD, storedNext)
                put(COL_LANG, lang)
                put(COL_FREQ, 1)
            }
            db.insertWithOnConflict(TABLE_USER_BIGRAMS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    fun suggestUserWords(prefix: String, lang: String, limit: Int = 5): List<String> {
        val normPrefix = normalizeForLookup(prefix, lang)
        if (normPrefix.isEmpty()) return emptyList()
        val escaped = normPrefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val out = ArrayList<String>(limit)
        readableDatabase.query(
            TABLE_USER_WORDS,
            arrayOf(COL_WORD),
            "$COL_LANG = ? AND ($COL_NORM_WORD LIKE ? ESCAPE '\\' OR $COL_WORD LIKE ? ESCAPE '\\')",
            arrayOf(lang, "$escaped%", "$escaped%"),
            null,
            null,
            "$COL_FREQ DESC",
            limit.toString()
        ).use { c ->
            while (c.moveToNext()) {
                out.add(c.getString(0))
            }
        }
        return out
    }

    fun suggestNextUserWords(previousWord: String, lang: String, limit: Int = 3): List<String> {
        val prevNorm = normalizeForLookup(previousWord, lang)
        if (prevNorm.isEmpty()) return emptyList()
        val out = ArrayList<String>(limit)
        readableDatabase.query(
            TABLE_USER_BIGRAMS,
            arrayOf(COL_NEXT_WORD),
            "$COL_LANG = ? AND $COL_PREV_WORD = ?",
            arrayOf(lang, prevNorm),
            null,
            null,
            "$COL_FREQ DESC",
            limit.toString()
        ).use { c ->
            while (c.moveToNext()) {
                out.add(c.getString(0))
            }
        }
        return out
    }

    @Synchronized
    fun resetLearnedWords() {
        writableDatabase.delete(TABLE_USER_WORDS, null, null)
        writableDatabase.delete(TABLE_USER_BIGRAMS, null, null)
        writableDatabase.delete(TABLE_REJECTED_WORDS, null, null)
    }

    private fun Cursor.toClipItem(): ClipItem = ClipItem(
        id = getLong(0),
        content = getString(1),
        category = ClipCategory.fromId(getString(2)),
        pinned = getInt(3) == 1,
        createdAt = getLong(4),
        updatedAt = getLong(5)
    )

    companion object {
        private const val DB_NAME = "keydroid.db"
        private const val DB_VERSION = 3

        private const val TABLE_CLIPS = "clips"
        private const val TABLE_REPLACEMENTS = "text_replacements"
        private const val TABLE_USER_WORDS = "user_words"
        private const val TABLE_USER_BIGRAMS = "user_bigrams"
        private const val TABLE_REJECTED_WORDS = "rejected_words"

        private const val COL_ID = "id"
        private const val COL_CONTENT = "content"
        private const val COL_HASH = "content_hash"
        private const val COL_CATEGORY = "category"
        private const val COL_PINNED = "pinned"
        private const val COL_CREATED_AT = "created_at"
        private const val COL_UPDATED_AT = "updated_at"

        private const val COL_SHORTCUT = "shortcut"
        private const val COL_PHRASE = "phrase"

        private const val COL_WORD = "word"
        private const val COL_NORM_WORD = "norm_word"
        private const val COL_LANG = "lang"
        private const val COL_FREQ = "freq"
        private const val COL_PREV_WORD = "prev_word"
        private const val COL_NEXT_WORD = "next_word"

        private val PROJECTION = arrayOf(
            COL_ID, COL_CONTENT, COL_CATEGORY, COL_PINNED, COL_CREATED_AT, COL_UPDATED_AT
        )

        @Volatile
        private var instance: ClipDatabase? = null

        fun getInstance(context: Context): ClipDatabase {
            return instance ?: synchronized(this) {
                instance ?: ClipDatabase(context).also { instance = it }
            }
        }

        fun normalizeForLookup(input: String, lang: String): String {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return ""
            if (lang != "ar") return trimmed.lowercase(Locale.US)
            return normalizeArabic(trimmed)
        }

        fun normalizeArabic(text: String): String {
            val sb = StringBuilder(text.length)
            for (ch in text) {
                when (ch) {
                    'أ', 'إ', 'آ', 'ٱ' -> sb.append('ا')
                    'ة' -> sb.append('ه')
                    'ى' -> sb.append('ي')
                    '\u0640' -> Unit
                    in '\u064B'..'\u0655', '\u0670' -> Unit
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        fun sha256(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(Character.forDigit((b.toInt() shr 4) and 0xF, 16))
                sb.append(Character.forDigit(b.toInt() and 0xF, 16))
            }
            return sb.toString()
        }
    }
}
