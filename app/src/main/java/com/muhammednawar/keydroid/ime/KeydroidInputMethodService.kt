package com.muhammednawar.keydroid.ime

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.muhammednawar.keydroid.KeydroidApp
import com.muhammednawar.keydroid.R
import com.muhammednawar.keydroid.data.ClipDatabase
import com.muhammednawar.keydroid.data.ClipboardCaptureManager
import com.muhammednawar.keydroid.data.KeyboardPrefs
import com.muhammednawar.keydroid.ui.MainActivity
import java.util.concurrent.Executors

class KeydroidInputMethodService : InputMethodService(),
    IosKeyboardView.OnKeyboardActionListener,
    ClipboardCaptureManager.Listener {

    private enum class ActivePanel {
        KEYBOARD,
        CLIPBOARD,
        EMOJI
    }

    private lateinit var prefs: KeyboardPrefs
    private lateinit var db: ClipDatabase
    private lateinit var clipboardCapture: ClipboardCaptureManager
    private lateinit var suggestionEngine: SuggestionEngine

    private val learnExecutor = Executors.newSingleThreadExecutor()

    private var audioManager: AudioManager? = null
    private var vibrator: Vibrator? = null

    private var outerRoot: LinearLayout? = null
    private var sheetContainer: LinearLayout? = null
    private var topBar: FrameLayout? = null
    private var suggestionSlotsContainer: LinearLayout? = null
    private var slotLeft: TextView? = null
    private var slotCenter: TextView? = null
    private var slotRight: TextView? = null
    private var div1: View? = null
    private var div2: View? = null
    private var quickPasteContainer: LinearLayout? = null
    private var quickPasteText: TextView? = null
    private var quickPasteClose: TextView? = null
    private var panelContainer: FrameLayout? = null

    // Clean repositioned Bottom Dock Bar (2 balanced buttons, clear of center Home gesture bar):
    // Left (inset): Clipboard pill/icon  |  Right (inset): Mic / Settings
    private var bottomDock: LinearLayout? = null
    private var dockClipboardPill: LinearLayout? = null
    private var dockClipboard: ImageView? = null
    private var dockClipboardLabel: TextView? = null
    private var dockClipDot: View? = null
    private var dockMicPill: LinearLayout? = null
    private var dockMic: ImageView? = null

    private var keyboardView: IosKeyboardView? = null
    private var clipboardPanel: ClipboardPanelView? = null
    private var emojiPanel: EmojiPanelView? = null

    private var theme: KeyboardTheme = KeyboardTheme.DARK
    private var activePanel: ActivePanel = ActivePanel.KEYBOARD
    private var language: KeyboardPrefs.KeyboardLanguage = KeyboardPrefs.KeyboardLanguage.AR
    private var page: KeyboardPage = KeyboardPage.LETTERS
    private var shiftState: ShiftState = ShiftState.OFF
    private var fieldHint: FieldHint = FieldHint.NORMAL
    private var currentImeAction: Int = EditorInfo.IME_ACTION_NONE
    private var returnLabel: String = "return"
    private var actionKeyBlue: Boolean = false
    private var isPasswordField: Boolean = false

    private data class PendingAutoCorrectUndo(
        val originalWord: String,
        val correctedWord: String,
        val trailing: String,
        val previousWord: String,
        val language: KeyboardPrefs.KeyboardLanguage
    )

    private var lastSpaceTapTime: Long = 0L
    private var currentSuggestion: SuggestionResult = SuggestionResult()
    private var hasUnreadClipBadge: Boolean = false
    private var pendingUndo: PendingAutoCorrectUndo? = null
    private var lastObservedDictResetAt: Long = 0L

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "dict_reset_at" && prefs.dictionaryResetAt != lastObservedDictResetAt) {
            lastObservedDictResetAt = prefs.dictionaryResetAt
            suggestionEngine.clearSessionCaches()
            pendingUndo = null
        }
        language = prefs.activeLanguage
        refreshThemeAndLayout()
    }

    override fun onCreate() {
        super.onCreate()
        val app = application as KeydroidApp
        prefs = app.prefs
        db = app.database
        clipboardCapture = app.clipboardCapture
        suggestionEngine = SuggestionEngine(db)

        audioManager = getSystemService(AudioManager::class.java)
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as? Vibrator
        }

        language = prefs.activeLanguage
        prefs.registerListener(prefListener)
        clipboardCapture.addListener(this)
        clipboardCapture.startListening()
    }

    override fun onDestroy() {
        prefs.unregisterListener(prefListener)
        clipboardCapture.removeListener(this)
        keyboardView?.cancelTimersAndPopups()
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val dp = resources.displayMetrics.density
        theme = KeyboardTheme.resolve(this, prefs.themeMode)

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, (2 * dp).toInt(), 0, 0)
        }
        outerRoot = outer

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        sheetContainer = sheet

        // ==================== Clean iOS 3-Slot QuickType Strip (44dp) ====================
        val bar = FrameLayout(this).apply {
            setPadding((8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (2 * dp).toInt())
        }
        topBar = bar

        val slotsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        suggestionSlotsContainer = slotsRow

        fun makeSlot(): TextView = TextView(this).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        val sLeft = makeSlot().apply { setOnClickListener { applySuggestionSlot(0) } }
        val sCenter = makeSlot().apply { setOnClickListener { applySuggestionSlot(1) } }
        val sRight = makeSlot().apply { setOnClickListener { applySuggestionSlot(2) } }
        slotLeft = sLeft
        slotCenter = sCenter
        slotRight = sRight

        val d1 = View(this).apply {
            layoutParams = LinearLayout.LayoutParams((1 * dp).toInt().coerceAtLeast(1), (20 * dp).toInt())
        }
        val d2 = View(this).apply {
            layoutParams = LinearLayout.LayoutParams((1 * dp).toInt().coerceAtLeast(1), (20 * dp).toInt())
        }
        div1 = d1
        div2 = d2

        slotsRow.addView(sLeft)
        slotsRow.addView(d1)
        slotsRow.addView(sCenter)
        slotsRow.addView(d2)
        slotsRow.addView(sRight)

        // Sleek iOS Quick-Paste Pill
        val qpRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding((14 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (32 * dp).toInt(),
                Gravity.CENTER
            )
        }
        quickPasteContainer = qpRow

        val qpText = TextView(this).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val clip = clipboardCapture.latestQuickPasteText
                if (!clip.isNullOrEmpty()) {
                    onKeyFeedback(false)
                    currentInputConnection?.commitText(clip, 1)
                    clipboardCapture.dismissQuickPaste()
                    hasUnreadClipBadge = false
                    updateTopBarDisplay()
                }
            }
        }
        quickPasteText = qpText

        val qpClose = TextView(this).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            setPadding((8 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
            setOnClickListener {
                clipboardCapture.dismissQuickPaste()
                updateTopBarDisplay()
            }
        }
        quickPasteClose = qpClose

        qpRow.addView(qpText)
        qpRow.addView(qpClose)

        bar.addView(slotsRow)
        bar.addView(qpRow)

        sheet.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (44 * dp).toInt()))

        // ==================== Main Content Area (Keyboard / Clipboard / Emoji) ====================
        val container = FrameLayout(this)
        panelContainer = container

        val kbView = IosKeyboardView(this).apply {
            listener = this@KeydroidInputMethodService
        }
        keyboardView = kbView

        val clipPanel = ClipboardPanelView(
            context = this,
            db = db,
            onPaste = { text ->
                onKeyFeedback(false)
                currentInputConnection?.commitText(text, 1)
                clipboardCapture.dismissQuickPaste()
                hasUnreadClipBadge = false
                setActivePanel(ActivePanel.KEYBOARD)
            },
            onOpenApp = { openCompanionApp() },
            onClose = { setActivePanel(ActivePanel.KEYBOARD) }
        ).apply { visibility = View.GONE }
        clipboardPanel = clipPanel

        val emPanel = EmojiPanelView(
            context = this,
            prefs = prefs,
            onEmojiClick = { emoji ->
                onKeyFeedback(false)
                currentInputConnection?.commitText(emoji, 1)
            },
            onBackspace = {
                onKeyFeedback(true)
                onBackspace()
            },
            onOpenClipboard = {
                onKeyFeedback(true)
                setActivePanel(ActivePanel.CLIPBOARD)
            },
            onClose = { setActivePanel(ActivePanel.KEYBOARD) }
        ).apply { visibility = View.GONE }
        emojiPanel = emPanel

        container.addView(kbView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        container.addView(clipPanel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        container.addView(emPanel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        sheet.addView(container, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // ==================== Repositioned Bottom Dock Bar (44dp) ====================
        // Now that Globe (🌐) is right next to Spacebar on Row 4, the 2 remaining bottom buttons
        // sit cleanly on Left (Clipboard pill) and Right (Mic/Settings pill), well clear of the center home bar!
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((22 * dp).toInt(), (4 * dp).toInt(), (22 * dp).toInt(), (8 * dp).toInt())
        }
        bottomDock = dock

        // Left button: Cliproid Clipboard pill
        val clipPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * dp).toInt(), (5 * dp).toInt(), (12 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (32 * dp).toInt())
            setOnClickListener {
                onKeyFeedback(true)
                togglePanel(ActivePanel.CLIPBOARD)
            }
            setOnLongClickListener {
                onKeyFeedback(true)
                openCompanionApp()
                true
            }
        }
        dockClipboardPill = clipPill

        val clipIv = ImageView(this).apply {
            setImageResource(R.drawable.ic_ios_clipboard)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams((18 * dp).toInt(), (18 * dp).toInt())
        }
        dockClipboard = clipIv

        val clipLbl = TextView(this).apply {
            text = "الحافظة"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding((6 * dp).toInt(), 0, 0, 0)
        }
        dockClipboardLabel = clipLbl

        val dot = View(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams((7 * dp).toInt(), (7 * dp).toInt()).apply {
                marginStart = (6 * dp).toInt()
            }
        }
        dockClipDot = dot

        clipPill.addView(clipIv)
        clipPill.addView(clipLbl)
        clipPill.addView(dot)

        val centerSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        // Right button: Mic / Settings pill
        val micPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding((14 * dp).toInt(), (5 * dp).toInt(), (14 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (32 * dp).toInt())
            setOnClickListener {
                onKeyFeedback(true)
                triggerVoiceOrSettings()
            }
            setOnLongClickListener {
                onKeyFeedback(true)
                openCompanionApp()
                true
            }
        }
        dockMicPill = micPill

        val micIv = ImageView(this).apply {
            setImageResource(R.drawable.ic_ios_mic)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams((19 * dp).toInt(), (19 * dp).toInt())
        }
        dockMic = micIv
        micPill.addView(micIv)

        dock.addView(clipPill)
        dock.addView(centerSpacer)
        dock.addView(micPill)

        sheet.addView(dock, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (44 * dp).toInt()))
        outer.addView(sheet)

        refreshThemeAndLayout()
        return outer
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        activePanel = ActivePanel.KEYBOARD
        pendingUndo = null
        clipboardCapture.captureNow(fromListener = false)

        configureForEditorInfo(info)
        updateAutoCapitalization()
        refreshThemeAndLayout()
        setActivePanel(ActivePanel.KEYBOARD)
        updateSuggestions()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        // Learn final word before user tapped app's Send button without pressing Space
        if (!isPasswordField) {
            val (prevWord, curWord) = getWordContextBeforeCursor()
            if (curWord.length >= 2) {
                learnImmediateAndPersist(prevWord, curWord, language)
            }
        }
        pendingUndo = null
        keyboardView?.cancelTimersAndPopups()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (activePanel == ActivePanel.KEYBOARD) {
            updateAutoCapitalization()
            updateSuggestions()
        }
    }

    override fun onClipboardUpdated(latestText: String?) {
        if (latestText != null) {
            hasUnreadClipBadge = true
        }
        if (activePanel == ActivePanel.CLIPBOARD) {
            clipboardPanel?.reload()
        }
        updateTopBarDisplay()
    }

    private fun configureForEditorInfo(info: EditorInfo?) {
        val inputType = info?.inputType ?: InputType.TYPE_CLASS_TEXT
        val typeClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION

        isPasswordField = typeClass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            ) || (typeClass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)

        page = when (typeClass) {
            InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_CLASS_PHONE,
            InputType.TYPE_CLASS_DATETIME -> KeyboardPage.NUMBERS_SYMBOLS
            else -> KeyboardPage.LETTERS
        }

        fieldHint = when {
            typeClass == InputType.TYPE_CLASS_TEXT &&
                (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) -> FieldHint.EMAIL
            typeClass == InputType.TYPE_CLASS_TEXT &&
                variation == InputType.TYPE_TEXT_VARIATION_URI -> FieldHint.URL
            else -> FieldHint.NORMAL
        }

        val imeOptions = info?.imeOptions ?: 0
        val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        currentImeAction = if (noEnterAction) {
            EditorInfo.IME_ACTION_NONE
        } else {
            imeOptions and EditorInfo.IME_MASK_ACTION
        }

        val isAr = language == KeyboardPrefs.KeyboardLanguage.AR
        val pair: Pair<String, Boolean> = when (currentImeAction) {
            EditorInfo.IME_ACTION_SEARCH -> (if (isAr) "بحث" else "search") to true
            EditorInfo.IME_ACTION_GO -> (if (isAr) "ذهاب" else "go") to true
            EditorInfo.IME_ACTION_SEND -> (if (isAr) "إرسال" else "send") to true
            EditorInfo.IME_ACTION_DONE -> (if (isAr) "تم" else "done") to true
            EditorInfo.IME_ACTION_NEXT -> (if (isAr) "التالي" else "next") to false
            else -> (if (isAr) "رجوع" else "return") to false
        }
        returnLabel = pair.first
        actionKeyBlue = pair.second
    }

    private fun refreshThemeAndLayout() {
        val kb = keyboardView ?: return
        val dp = resources.displayMetrics.density
        theme = KeyboardTheme.resolve(this, prefs.themeMode)

        val isAr = language == KeyboardPrefs.KeyboardLanguage.AR
        returnLabel = when (currentImeAction) {
            EditorInfo.IME_ACTION_SEARCH -> if (isAr) "بحث" else "search"
            EditorInfo.IME_ACTION_GO -> if (isAr) "ذهاب" else "go"
            EditorInfo.IME_ACTION_SEND -> if (isAr) "إرسال" else "send"
            EditorInfo.IME_ACTION_DONE -> if (isAr) "تم" else "done"
            EditorInfo.IME_ACTION_NEXT -> if (isAr) "التالي" else "next"
            else -> if (isAr) "رجوع" else "return"
        }

        outerRoot?.setBackgroundColor(theme.outerBg)

        val r = 22f * dp
        sheetContainer?.background = GradientDrawable().apply {
            setColor(theme.keyboardBg)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setStroke((0.8f * dp).toInt().coerceAtLeast(1), theme.sheetStroke)
        }

        div1?.setBackgroundColor(theme.divider)
        div2?.setBackgroundColor(theme.divider)

        dockMicPill?.background = GradientDrawable().apply {
            setColor(theme.funcKeyBg)
            cornerRadius = 16f * dp
        }
        dockMic?.setColorFilter(theme.keyText)
        dockClipboardLabel?.text = if (isAr) "الحافظة" else "Clipboard"
        dockClipDot?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(theme.accentBlue)
        }

        val rows = KeyboardLayouts.buildRows(
            language = language,
            page = page,
            shiftState = shiftState,
            returnLabel = returnLabel,
            showNumberRow = prefs.showNumberRow,
            arabicIndicDigits = prefs.arabicIndicDigits,
            arabicLayoutStyle = prefs.arabicLayoutStyle,
            fieldHint = fieldHint
        )

        kb.configure(
            theme = theme,
            rows = rows,
            shiftState = shiftState,
            actionKeyBlue = actionKeyBlue,
            characterPreview = prefs.characterPreview,
            spacebarTrackpad = prefs.spacebarTrackpad,
            smartDelete = prefs.smartDelete,
            oneHandedMode = prefs.oneHandedMode,
            heightScale = prefs.keyboardHeight.scale
        )

        val baseHeight = kb.getPreferredHeightPx()
        val fullDrawerHeight = baseHeight + (44 * dp).toInt()
        clipboardPanel?.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            fullDrawerHeight
        )
        emojiPanel?.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            fullDrawerHeight
        )

        clipboardPanel?.applyTheme(theme)
        emojiPanel?.applyTheme(theme, language)
        updateTopBarDisplay()
    }

    private fun togglePanel(target: ActivePanel) {
        if (activePanel == target) {
            setActivePanel(ActivePanel.KEYBOARD)
        } else {
            setActivePanel(target)
        }
    }

    private fun setActivePanel(panel: ActivePanel) {
        activePanel = panel
        keyboardView?.cancelTimersAndPopups()

        topBar?.visibility = if (panel == ActivePanel.KEYBOARD) View.VISIBLE else View.GONE
        keyboardView?.visibility = if (panel == ActivePanel.KEYBOARD) View.VISIBLE else View.GONE
        clipboardPanel?.visibility = if (panel == ActivePanel.CLIPBOARD) View.VISIBLE else View.GONE
        emojiPanel?.visibility = if (panel == ActivePanel.EMOJI) View.VISIBLE else View.GONE

        if (panel == ActivePanel.CLIPBOARD) {
            hasUnreadClipBadge = false
            clipboardPanel?.reload()
        } else if (panel == ActivePanel.EMOJI) {
            emojiPanel?.refresh()
        }
        updateTopBarDisplay()
    }

    private fun updateTopBarDisplay() {
        val dp = resources.displayMetrics.density
        val isClipOpen = (activePanel == ActivePanel.CLIPBOARD)

        dockClipboardPill?.background = GradientDrawable().apply {
            setColor(if (isClipOpen) theme.accentBlue else theme.funcKeyBg)
            cornerRadius = 16f * dp
        }
        val clipTint = if (isClipOpen) theme.actionKeyText else theme.keyText
        dockClipboard?.setColorFilter(clipTint)
        dockClipboardLabel?.setTextColor(clipTint)
        dockClipDot?.visibility = if (hasUnreadClipBadge && !isClipOpen) View.VISIBLE else View.GONE

        val currentWord = getCurrentWordBeforeCursor()
        val showQuickPaste = prefs.showQuickPasteBar &&
            !isPasswordField &&
            currentWord.isEmpty() &&
            clipboardCapture.isQuickPasteFresh() &&
            activePanel == ActivePanel.KEYBOARD

        if (showQuickPaste) {
            val clip = clipboardCapture.latestQuickPasteText.orEmpty().replace('\n', ' ')
            quickPasteContainer?.visibility = View.VISIBLE
            suggestionSlotsContainer?.visibility = View.GONE
            quickPasteContainer?.background = GradientDrawable().apply {
                setColor(theme.keyBg)
                cornerRadius = 16f * dp
            }
            quickPasteText?.text = "لصق: $clip"
            quickPasteText?.setTextColor(theme.keyText)
            quickPasteClose?.setTextColor(theme.keySecondaryText)
        } else {
            quickPasteContainer?.visibility = View.GONE
            suggestionSlotsContainer?.visibility = View.VISIBLE
            renderSuggestionSlots()
        }
    }

    private fun renderSuggestionSlots() {
        val dp = resources.displayMetrics.density
        val currentWord = getCurrentWordBeforeCursor()
        val hasPredictions = !currentSuggestion.left.isNullOrEmpty() ||
            !currentSuggestion.center.isNullOrEmpty() ||
            !currentSuggestion.right.isNullOrEmpty()

        // Show starter words only when truly empty (no current word AND no next-word prediction!)
        val showStarters = currentWord.isEmpty() &&
            !hasPredictions &&
            page == KeyboardPage.LETTERS &&
            prefs.predictiveText &&
            !isPasswordField

        val leftText: String
        val centerText: String
        val rightText: String

        if (showStarters) {
            if (language == KeyboardPrefs.KeyboardLanguage.AR) {
                leftText = "يا"
                centerText = "أنا"
                rightText = "ما"
            } else {
                leftText = "I"
                centerText = "The"
                rightText = "I'm"
            }
        } else {
            leftText = currentSuggestion.left.orEmpty()
            centerText = currentSuggestion.center.orEmpty()
            rightText = currentSuggestion.right.orEmpty()
        }

        slotLeft?.text = leftText
        slotCenter?.text = centerText
        slotRight?.text = rightText

        slotLeft?.setTextColor(theme.suggestionText)
        slotRight?.setTextColor(theme.suggestionText)

        val highlightCenter = !showStarters &&
            (currentSuggestion.centerIsReplacement || currentSuggestion.centerIsAutoCorrect) &&
            centerText.isNotEmpty()
        if (highlightCenter) {
            slotCenter?.setTextColor(theme.accentBlue)
            slotCenter?.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            slotCenter?.background = GradientDrawable().apply {
                setColor(theme.suggestionHighlightBg)
                cornerRadius = 8f * dp
            }
        } else {
            slotCenter?.setTextColor(theme.suggestionText)
            slotCenter?.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            slotCenter?.background = null
        }
    }

    // ==================== Keyboard Action Callbacks ====================

    override fun onKeyText(text: String) {
        val ic = currentInputConnection ?: return
        var output = text

        // Typing a new letter accepts any previous pending auto-correction
        val accepted = pendingUndo
        if (accepted != null && !(output.length == 1 && output[0] in ".?!,،؛؟")) {
            learnImmediateAndPersist(accepted.previousWord, accepted.correctedWord, accepted.language)
            pendingUndo = null
        }

        if (prefs.smartPunctuation) {
            val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
            if (output == "-" && before.endsWith("-")) {
                ic.deleteSurroundingText(1, 0)
                output = "—"
            } else if (output == "\"") {
                val prevChar = before.lastOrNull()
                output = if (prevChar == null || prevChar.isWhitespace() || prevChar == '(' || prevChar == '[') "“" else "”"
            } else if (output == "'") {
                val prevChar = before.lastOrNull()
                output = if (prevChar == null || prevChar.isWhitespace() || prevChar == '(' || prevChar == '[') "‘" else "’"
            }
        }

        if (output.length == 1 && output[0] in ".?!,،؛؟" && !isPasswordField) {
            val (prevWord, curWord) = getWordContextBeforeCursor()
            val applied = tryCommitReplacementOrAutocorrect(curWord, prevWord, trailing = output)
            if (applied == null && curWord.length >= 2) {
                learnImmediateAndPersist(prevWord, curWord, language)
            }
        }

        ic.commitText(output, 1)

        if (shiftState == ShiftState.SHIFTED && page == KeyboardPage.LETTERS) {
            shiftState = ShiftState.OFF
            refreshThemeAndLayout()
        }

        updateSuggestions()
    }

    override fun onShiftTap() {
        shiftState = when (shiftState) {
            ShiftState.OFF -> ShiftState.SHIFTED
            ShiftState.SHIFTED, ShiftState.CAPS_LOCK -> ShiftState.OFF
        }
        refreshThemeAndLayout()
    }

    override fun onShiftDoubleTap() {
        shiftState = if (prefs.enableCapsLock) {
            if (shiftState == ShiftState.CAPS_LOCK) ShiftState.OFF else ShiftState.CAPS_LOCK
        } else {
            ShiftState.SHIFTED
        }
        refreshThemeAndLayout()
    }

    override fun onBackspace() {
        val ic = currentInputConnection ?: return

        // Apple iOS signature behavior:
        // Pressing Backspace right after an auto-correction instantly REVERTS to the user's
        // original word and permanently learns + whitelists it so it is never corrected again!
        val undo = pendingUndo
        if (undo != null) {
            pendingUndo = null
            val expected = undo.correctedWord + undo.trailing
            val before = ic.getTextBeforeCursor(expected.length, 0)?.toString().orEmpty()
            if (before == expected) {
                ic.deleteSurroundingText(expected.length, 0)
                ic.commitText(undo.originalWord, 1)
                rejectAndPersist(undo.originalWord, undo.previousWord, undo.language)
                updateAutoCapitalization()
                updateSuggestions()
                return
            }
        }

        val selected = ic.getSelectedText(0)
        if (!TextUtils.isEmpty(selected)) {
            ic.commitText("", 1)
        } else {
            val before = ic.getTextBeforeCursor(2, 0)
            if (before != null && before.length == 2 && Character.isLowSurrogate(before[1])) {
                ic.deleteSurroundingText(2, 0)
            } else {
                ic.deleteSurroundingText(1, 0)
            }
        }
        updateAutoCapitalization()
        updateSuggestions()
    }

    override fun onBackspaceWord() {
        pendingUndo = null
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(40, 0)?.toString().orEmpty()
        if (before.isEmpty()) return
        var i = before.length - 1
        while (i > 0 && before[i].isWhitespace()) i--
        while (i > 0 && !before[i - 1].isWhitespace()) i--
        val deleteLen = before.length - i
        if (deleteLen > 0) {
            ic.deleteSurroundingText(deleteLen, 0)
        }
        updateAutoCapitalization()
        updateSuggestions()
    }

    override fun onModeSymbols() {
        page = KeyboardPage.NUMBERS_SYMBOLS
        refreshThemeAndLayout()
    }

    override fun onModeLetters() {
        page = KeyboardPage.LETTERS
        updateAutoCapitalization()
        refreshThemeAndLayout()
    }

    override fun onModeMoreSymbols() {
        page = KeyboardPage.MORE_SYMBOLS
        refreshThemeAndLayout()
    }

    override fun onEmojiTap() {
        togglePanel(ActivePanel.EMOJI)
    }

    override fun onGlobeTap() {
        pendingUndo = null
        language = if (language == KeyboardPrefs.KeyboardLanguage.EN) {
            KeyboardPrefs.KeyboardLanguage.AR
        } else {
            KeyboardPrefs.KeyboardLanguage.EN
        }
        prefs.activeLanguage = language
        page = KeyboardPage.LETTERS
        if (activePanel != ActivePanel.KEYBOARD) {
            setActivePanel(ActivePanel.KEYBOARD)
        }
        updateAutoCapitalization()
        refreshThemeAndLayout()
        updateSuggestions()
    }

    override fun onGlobeLongPress() {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.showInputMethodPicker()
    }

    override fun onSpaceTap() {
        val ic = currentInputConnection ?: return
        val now = System.currentTimeMillis()

        // Confirm any prior pending undo when hitting another space
        pendingUndo?.let { prevUndo ->
            learnImmediateAndPersist(prevUndo.previousWord, prevUndo.correctedWord, prevUndo.language)
            pendingUndo = null
        }

        if (prefs.periodShortcut && (now - lastSpaceTapTime) < 340L) {
            val before = ic.getTextBeforeCursor(3, 0)?.toString().orEmpty()
            if (before.endsWith(" ") && before.length >= 2 && before[before.length - 2].isLetterOrDigit()) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(". ", 1)
                lastSpaceTapTime = 0L
                updateAutoCapitalization()
                updateSuggestions()
                return
            }
        }
        lastSpaceTapTime = now

        if (!isPasswordField) {
            val (prevWord, wordBefore) = getWordContextBeforeCursor()
            val applied = tryCommitReplacementOrAutocorrect(wordBefore, prevWord, trailing = " ")
            if (applied == null && wordBefore.length >= 2) {
                learnImmediateAndPersist(prevWord, wordBefore, language)
            }
        }

        ic.commitText(" ", 1)

        if (page != KeyboardPage.LETTERS) {
            page = KeyboardPage.LETTERS
        }
        updateAutoCapitalization()
        refreshThemeAndLayout()
        updateSuggestions()
    }

    override fun onReturnTap() {
        val ic = currentInputConnection ?: return
        pendingUndo = null
        if (!isPasswordField) {
            val (prevWord, wordBefore) = getWordContextBeforeCursor()
            val applied = tryCommitReplacementOrAutocorrect(wordBefore, prevWord, trailing = "\n")
            if (applied == null && wordBefore.length >= 2) {
                learnImmediateAndPersist(prevWord, wordBefore, language)
            }
        }
        val handled = when (currentImeAction) {
            EditorInfo.IME_ACTION_SEARCH,
            EditorInfo.IME_ACTION_GO,
            EditorInfo.IME_ACTION_SEND,
            EditorInfo.IME_ACTION_DONE,
            EditorInfo.IME_ACTION_NEXT -> ic.performEditorAction(currentImeAction)
            else -> false
        }
        if (!handled) {
            ic.commitText("\n", 1)
        }
        updateAutoCapitalization()
        updateSuggestions()
    }

    override fun onTrackpadMove(dxSteps: Int, dySteps: Int) {
        pendingUndo = null
        if (dxSteps > 0) {
            repeat(dxSteps) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT) }
        } else if (dxSteps < 0) {
            repeat(-dxSteps) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT) }
        }
        if (dySteps > 0) {
            repeat(dySteps) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_DOWN) }
        } else if (dySteps < 0) {
            repeat(-dySteps) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_UP) }
        }
    }

    override fun onOneHandedSwitch(newMode: KeyboardPrefs.OneHandedMode) {
        prefs.oneHandedMode = newMode
        refreshThemeAndLayout()
    }

    override fun onKeyFeedback(isFunctional: Boolean) {
        if (prefs.keyClickSound) {
            val fx = if (isFunctional) AudioManager.FX_KEYPRESS_DELETE else AudioManager.FX_KEYPRESS_STANDARD
            runCatching { audioManager?.playSoundEffect(fx, 0.55f) }
        }
        if (prefs.hapticFeedback) {
            runCatching {
                val vib = vibrator ?: return
                if (!vib.hasVibrator()) return
                val duration = if (isFunctional) 14L else 9L
                vib.vibrate(VibrationEffect.createOneShot(duration, 75))
            }
        }
    }

    // ==================== Helpers ====================

    private fun learnImmediateAndPersist(
        prevWord: String,
        committedWord: String,
        lang: KeyboardPrefs.KeyboardLanguage,
        boost: Int = 1
    ) {
        if (committedWord.length < 2 || committedWord.contains(' ')) return
        suggestionEngine.recordInMemoryLearning(prevWord, committedWord, lang, boost)
        learnExecutor.execute {
            runCatching { suggestionEngine.persistLearning(prevWord, committedWord, lang, boost) }
        }
    }

    private fun rejectAndPersist(
        originalWord: String,
        prevWord: String,
        lang: KeyboardPrefs.KeyboardLanguage
    ) {
        if (originalWord.isEmpty() || originalWord.contains(' ')) return
        suggestionEngine.rejectAutoCorrectionAndLearn(originalWord, prevWord, lang)
        learnExecutor.execute {
            runCatching { suggestionEngine.persistLearning(prevWord, originalWord, lang, boost = 5) }
        }
    }

    private fun triggerVoiceOrSettings() {
        val imm = getSystemService(InputMethodManager::class.java)
        if (imm != null) {
            for (imi in imm.enabledInputMethodList) {
                for (i in 0 until imi.subtypeCount) {
                    val subtype = imi.getSubtypeAt(i)
                    if (subtype.mode.equals("voice", ignoreCase = true)) {
                        val switched = runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                switchInputMethod(imi.id, subtype)
                            } else {
                                switchInputMethod(imi.id)
                            }
                            true
                        }.getOrDefault(false)
                        if (switched) return
                    }
                }
            }
        }
        openCompanionApp()
    }

    private fun tryCommitReplacementOrAutocorrect(
        word: String,
        prevWord: String,
        trailing: String
    ): String? {
        val ic = currentInputConnection ?: return null
        if (word.isEmpty()) return null

        val replacement = suggestionEngine.findTextReplacement(word)
        if (replacement != null) {
            ic.deleteSurroundingText(word.length, 0)
            ic.commitText(replacement, 1)
            pendingUndo = PendingAutoCorrectUndo(word, replacement, trailing, prevWord, language)
            return replacement
        }

        if (prefs.autoCorrection && currentSuggestion.centerIsAutoCorrect && !currentSuggestion.center.isNullOrEmpty()) {
            val fix = currentSuggestion.center!!
            ic.deleteSurroundingText(word.length, 0)
            ic.commitText(fix, 1)
            pendingUndo = PendingAutoCorrectUndo(word, fix, trailing, prevWord, language)
            return fix
        }
        return null
    }

    private fun applySuggestionSlot(slotIndex: Int) {
        val ic = currentInputConnection ?: return
        val rawSlot = when (slotIndex) {
            0 -> slotLeft?.text?.toString()
            1 -> slotCenter?.text?.toString()
            2 -> slotRight?.text?.toString()
            else -> null
        } ?: return

        val isQuotedLiteral = slotIndex == 0 && rawSlot.startsWith("\"") && rawSlot.endsWith("\"")
        val slotText = rawSlot.removeSurrounding("\"").trim()
        if (slotText.isEmpty()) return

        onKeyFeedback(false)
        pendingUndo = null
        val (prevWord, currentWord) = getWordContextBeforeCursor()
        if (currentWord.isNotEmpty()) {
            ic.deleteSurroundingText(currentWord.length, 0)
        }
        ic.commitText("$slotText ", 1)
        if (!isPasswordField) {
            if (isQuotedLiteral) {
                // Tapping the quoted left slot ("word") explicitly teaches & whitelists your exact word!
                rejectAndPersist(slotText, prevWord, language)
            } else {
                learnImmediateAndPersist(prevWord, slotText, language)
            }
        }
        updateAutoCapitalization()
        updateSuggestions()
    }

    private fun updateAutoCapitalization() {
        if (language != KeyboardPrefs.KeyboardLanguage.EN || page != KeyboardPage.LETTERS) return
        if (shiftState == ShiftState.CAPS_LOCK) return

        val shouldCap = if (!prefs.autoCapitalization || isPasswordField) {
            false
        } else {
            val ic = currentInputConnection
            if (ic == null) {
                false
            } else {
                val before = ic.getTextBeforeCursor(4, 0)?.toString().orEmpty()
                before.isEmpty() ||
                    before.endsWith("\n") ||
                    before.endsWith(". ") ||
                    before.endsWith("! ") ||
                    before.endsWith("? ")
            }
        }

        val target = if (shouldCap) ShiftState.SHIFTED else ShiftState.OFF
        if (shiftState != target) {
            shiftState = target
            refreshThemeAndLayout()
        }
    }

    private fun isWordChar(c: Char): Boolean =
        c.isLetterOrDigit() || c == '\'' || c == 'ـ' || (c in '\u064B'..'\u0655') || c == '\u0670'

    private fun getCurrentWordBeforeCursor(): String {
        val before = currentInputConnection?.getTextBeforeCursor(40, 0)?.toString().orEmpty()
        if (before.isEmpty()) return ""
        var i = before.length - 1
        while (i >= 0 && isWordChar(before[i])) i--
        return before.substring(i + 1)
    }

    /**
     * Returns Pair(previousWord, currentWord).
     * - While typing "عامل اي" -> Pair("عامل", "اي")
     * - Right after Space "عامل " -> Pair("عامل", "")
     * - After newline/sentence punctuation -> Pair("", "")
     */
    private fun getWordContextBeforeCursor(): Pair<String, String> {
        val before = currentInputConnection?.getTextBeforeCursor(64, 0)?.toString().orEmpty()
        if (before.isEmpty()) return "" to ""

        var endCur = before.length
        var startCur = endCur
        while (startCur > 0 && isWordChar(before[startCur - 1])) {
            startCur--
        }
        val curWord = before.substring(startCur, endCur)

        // Walk back over horizontal spaces only (do NOT cross newlines or sentence-ending punctuation)
        var endPrev = startCur
        while (endPrev > 0 && before[endPrev - 1] == ' ') {
            endPrev--
        }
        if (endPrev == startCur && curWord.isNotEmpty()) {
            // Character right before currentWord wasn't space (e.g. punctuation or start)
            return "" to curWord
        }
        var startPrev = endPrev
        while (startPrev > 0 && isWordChar(before[startPrev - 1])) {
            startPrev--
        }
        val prevWord = before.substring(startPrev, endPrev)
        return prevWord to curWord
    }

    private fun updateSuggestions() {
        if (isPasswordField) {
            currentSuggestion = SuggestionResult()
            updateTopBarDisplay()
            return
        }
        val (prevWord, currentWord) = getWordContextBeforeCursor()
        currentSuggestion = suggestionEngine.suggest(
            currentWord = currentWord,
            previousWord = prevWord,
            language = language,
            enablePredictive = prefs.predictiveText,
            enableAutoCorrect = prefs.autoCorrection
        )
        updateTopBarDisplay()
    }

    private fun openCompanionApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { startActivity(intent) }
    }
}
