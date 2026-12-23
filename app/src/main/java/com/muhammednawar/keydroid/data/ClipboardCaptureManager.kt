package com.muhammednawar.keydroid.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * Play-Store compliant Clipboard Capture Manager.
 * Uses Android's official ClipboardManager APIs — when Keydroid is the active IME
 * (or when Keydroid's companion app is in foreground), Android grants standard
 * clipboard read access with zero restricted permissions.
 */
class ClipboardCaptureManager(
    private val context: Context,
    private val db: ClipDatabase,
    private val prefs: KeyboardPrefs
) {
    interface Listener {
        fun onClipboardUpdated(latestText: String?)
    }

    private val clipboardManager: ClipboardManager? =
        context.getSystemService(ClipboardManager::class.java)
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile
    private var isRegistered = false

    @Volatile
    private var lastSelfCopiedHash: String? = null

    @Volatile
    private var lastSelfCopiedAt: Long = 0L

    @Volatile
    var latestQuickPasteText: String? = null
        private set

    @Volatile
    var latestQuickPasteTime: Long = 0L
        private set

    private val primaryClipListener = ClipboardManager.OnPrimaryClipChangedListener {
        captureNow(fromListener = true)
    }

    fun startListening() {
        if (isRegistered) return
        val cm = clipboardManager ?: return
        runCatching {
            cm.addPrimaryClipChangedListener(primaryClipListener)
            isRegistered = true
        }
        captureNow(fromListener = false)
    }

    fun stopListening() {
        if (!isRegistered) return
        val cm = clipboardManager ?: return
        runCatching {
            cm.removePrimaryClipChangedListener(primaryClipListener)
        }
        isRegistered = false
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun dismissQuickPaste() {
        latestQuickPasteText = null
    }

    fun copyFromApp(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        markSelfCopied(trimmed)
        clipboardManager?.setPrimaryClip(ClipData.newPlainText("Keydroid", trimmed))
    }

    fun markSelfCopied(text: String) {
        lastSelfCopiedHash = ClipDatabase.sha256(text.trim())
        lastSelfCopiedAt = System.currentTimeMillis()
    }

    fun captureNow(fromListener: Boolean = false) {
        if (!prefs.clipboardAutoSave) return
        val cm = clipboardManager ?: return
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return
        if (clip.itemCount <= 0) return

        if (prefs.skipSensitive) {
            val isSensitive = clip.description?.extras?.getBoolean(
                "android.content.extra.IS_SENSITIVE",
                false
            ) == true
            if (isSensitive) return
        }

        val rawText = clip.getItemAt(0)?.text?.toString()
            ?: runCatching { clip.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
        val trimmed = rawText?.trim().orEmpty()
        if (trimmed.isEmpty()) return

        val now = System.currentTimeMillis()
        val hash = ClipDatabase.sha256(trimmed)
        if (hash == lastSelfCopiedHash && (now - lastSelfCopiedAt) < 2500L) {
            return
        }

        if (fromListener) {
            latestQuickPasteText = trimmed
            latestQuickPasteTime = now
        }

        ioExecutor.execute {
            val saved = db.insertOrBump(trimmed, prefs.deduplicate)
            if (saved || fromListener) {
                mainHandler.post {
                    for (l in listeners) {
                        l.onClipboardUpdated(if (fromListener) trimmed else null)
                    }
                }
            }
        }
    }

    fun isQuickPasteFresh(): Boolean {
        val text = latestQuickPasteText ?: return false
        if (text.isBlank()) return false
        return (System.currentTimeMillis() - latestQuickPasteTime) <= QUICK_PASTE_TTL_MS
    }

    companion object {
        private const val QUICK_PASTE_TTL_MS = 2 * 60 * 1000L // 2 minutes like iOS/Gboard quick paste
    }
}
