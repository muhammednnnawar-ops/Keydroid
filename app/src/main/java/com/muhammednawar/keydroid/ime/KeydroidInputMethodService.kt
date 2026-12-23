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
import android.widget.LinearLayout
import android.widget.TextView
import com.muhammednawar.keydroid.KeydroidApp
import com.muhammednawar.keydroid.data.ClipDatabase
import com.muhammednawar.keydroid.data.ClipboardCaptureManager
import com.muhammednawar.keydroid.data.KeyboardPrefs
import com.muhammednawar.keydroid.ui.MainActivity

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

    private var audioManager: AudioManager? = null
    private var vibrator: Vibrator? = null

    private var rootLayout: LinearLayout? = null
    private var topBar: LinearLayout? = null
    private var btnClipboard: TextView? = null
    private var btnEmoji: TextView? = null
    private var btnSettings: TextView? = null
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

    private var keyboardView: IosKeyboardView? = null
    private var clipboardPanel: ClipboardPanelView? = null
    private var emojiPanel: EmojiPanelView? = null

    private var theme: KeyboardTheme = KeyboardTheme.LIGHT
    private var activePanel: ActivePanel = ActivePanel.KEYBOARD
    private var language: KeyboardPrefs.KeyboardLanguage = KeyboardPrefs.KeyboardLanguage.EN
    private var page: KeyboardPage = KeyboardPage.LETTERS
    private var shiftState: ShiftState = ShiftState.OFF
    private var fieldHint: FieldHint = FieldHint.NORMAL
    private var currentImeAction: Int = EditorInfo.IME_ACTION_NONE
    private var returnLabel: String = "return"
    private var actionKeyBlue: Boolean = false
    private var isPasswordField: Boolean = false

    private var lastSpaceTapTime: Long = 0L
    private var currentSuggestion: SuggestionResult = SuggestionResult()
    private var hasUnreadClipBadge: Boolean = false

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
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

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        rootLayout = root

        // ==================== iOS QuickType & Action Strip (44dp) ====================
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * dp).toInt(), (3 * dp).toInt(), (6 * dp).toInt(), (3 * dp).toInt())
        }
        topBar = bar

        val clipBtn = TextView(this).apply {
            text = "📋"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
            layoutParams = LinearLayout.LayoutParams((38 * dp).toInt(), (36 * dp).toInt())
            setOnClickListener {
                onKeyFeedback(true)
                togglePanel(ActivePanel.CLIPBOARD)
            }
        }
        btnClipboard = clipBtn

        val emojiBtn = TextView(this).apply {
            text = "☺"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
            layoutParams = LinearLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt())
            setOnClickListener {
                onKeyFeedback(true)
                togglePanel(ActivePanel.EMOJI)
            }
        }
        btnEmoji = emojiBtn

        // Center area: either 3-slot QuickType suggestions OR iOS Quick-Paste Pill
        val centerFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, (36 * dp).toInt(), 1f).apply {
                marginStart = (4 * dp).toInt()
                marginEnd = (4 * dp).toInt()
            }
        }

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
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f)
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        val sLeft = makeSlot().apply { setOnClickListener { applySuggestionSlot(0) } }
        val sCenter = makeSlot().apply { setOnClickListener { applySuggestionSlot(1) } }
        val sRight = makeSlot().apply { setOnClickListener { applySuggestionSlot(2) } }
        slotLeft = sLeft
        slotCenter = sCenter
        slotRight = sRight

        val d1 = View(this).apply {
            layoutParams = LinearLayout.LayoutParams((1 * dp).toInt(), (20 * dp).toInt())
        }
        val d2 = View(this).apply {
            layoutParams = LinearLayout.LayoutParams((1 * dp).toInt(), (20 * dp).toInt())
        }
        div1 = d1
        div2 = d2

        slotsRow.addView(sLeft)
        slotsRow.addView(d1)
        slotsRow.addView(sCenter)
        slotsRow.addView(d2)
        slotsRow.addView(sRight)

        // Quick-Paste Pill (appears when user recently copied text)
        val qpRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding((10 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (30 * dp).toInt(),
                Gravity.CENTER
            )
        }
        quickPasteContainer = qpRow

        val qpText = TextView(this).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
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
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            setPadding((8 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt())
            setOnClickListener {
                clipboardCapture.dismissQuickPaste()
                updateTopBarDisplay()
            }
        }
        quickPasteClose = qpClose

        qpRow.addView(qpText)
        qpRow.addView(qpClose)

        centerFrame.addView(slotsRow)
        centerFrame.addView(qpRow)

        val settingsBtn = TextView(this).apply {
            text = "⚙"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18.5f)
            layoutParams = LinearLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt())
            setOnClickListener {
                onKeyFeedback(true)
                openCompanionApp()
            }
        }
        btnSettings = settingsBtn

        bar.addView(clipBtn)
        bar.addView(emojiBtn)
        bar.addView(centerFrame)
        bar.addView(settingsBtn)

        root.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (42 * dp).toInt()))

        // ==================== Content Container (Keyboard / Clipboard / Emoji) ====================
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
            onClose = { setActivePanel(ActivePanel.KEYBOARD) }
        ).apply { visibility = View.GONE }
        emojiPanel = emPanel

        container.addView(kbView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        container.addView(clipPanel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        container.addView(emPanel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        root.addView(container, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        refreshThemeAndLayout()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        activePanel = ActivePanel.KEYBOARD
        clipboardCapture.captureNow(fromListener = false)

        configureForEditorInfo(info)
        updateAutoCapitalization()
        refreshThemeAndLayout()
        setActivePanel(ActivePanel.KEYBOARD)
        updateSuggestions()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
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
        theme = KeyboardTheme.resolve(this, prefs.themeMode)

        // Update return label language when language switches
        val isAr = language == KeyboardPrefs.KeyboardLanguage.AR
        returnLabel = when (currentImeAction) {
            EditorInfo.IME_ACTION_SEARCH -> if (isAr) "بحث" else "search"
            EditorInfo.IME_ACTION_GO -> if (isAr) "ذهاب" else "go"
            EditorInfo.IME_ACTION_SEND -> if (isAr) "إرسال" else "send"
            EditorInfo.IME_ACTION_DONE -> if (isAr) "تم" else "done"
            EditorInfo.IME_ACTION_NEXT -> if (isAr) "التالي" else "next"
            else -> if (isAr) "رجوع" else "return"
        }

        rootLayout?.setBackgroundColor(theme.keyboardBg)
        topBar?.setBackgroundColor(theme.toolbarBg)
        btnEmoji?.setTextColor(theme.keyText)
        btnSettings?.setTextColor(theme.keyText)
        div1?.setBackgroundColor(theme.divider)
        div2?.setBackgroundColor(theme.divider)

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

        val targetHeight = kb.getPreferredHeightPx()
        clipboardPanel?.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            targetHeight
        )
        emojiPanel?.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            targetHeight
        )

        clipboardPanel?.applyTheme(theme)
        emojiPanel?.applyTheme(theme)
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
        keyboardView?.visibility = if (panel == ActivePanel.KEYBOARD) View.VISIBLE else View.INVISIBLE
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
        btnClipboard?.background = if (activePanel == ActivePanel.CLIPBOARD) {
            GradientDrawable().apply {
                setColor(theme.accentBlue)
                cornerRadius = 8f * dp
            }
        } else if (hasUnreadClipBadge) {
            GradientDrawable().apply {
                setColor(theme.suggestionHighlightBg)
                cornerRadius = 8f * dp
                setStroke((1.2f * dp).toInt(), theme.accentBlue)
            }
        } else null

        btnEmoji?.background = if (activePanel == ActivePanel.EMOJI) {
            GradientDrawable().apply {
                setColor(theme.accentBlue)
                cornerRadius = 8f * dp
            }
        } else null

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
                setColor(theme.drawerCardBg)
                cornerRadius = 15f * dp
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
        slotLeft?.text = currentSuggestion.left.orEmpty()
        slotCenter?.text = currentSuggestion.center.orEmpty()
        slotRight?.text = currentSuggestion.right.orEmpty()

        slotLeft?.setTextColor(theme.suggestionText)
        slotRight?.setTextColor(theme.suggestionText)

        val highlightCenter = (currentSuggestion.centerIsReplacement || currentSuggestion.centerIsAutoCorrect) &&
            !currentSuggestion.center.isNullOrEmpty()
        if (highlightCenter) {
            slotCenter?.setTextColor(theme.accentBlue)
            slotCenter?.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            slotCenter?.background = GradientDrawable().apply {
                setColor(theme.suggestionHighlightBg)
                cornerRadius = 7f * dp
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

        // Authentic iOS Smart Punctuation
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

        // If user types sentence-ending punctuation after a Text Replacement shortcut, expand it first
        if (output.length == 1 && output[0] in ".?!,،؛؟" && !isPasswordField) {
            tryCommitReplacementOrAutocorrect()
        }

        ic.commitText(output, 1)

        // Release single-shot Shift after typing a letter
        if (shiftState == ShiftState.SHIFTED && page == KeyboardPage.LETTERS) {
            shiftState = ShiftState.OFF
            refreshThemeAndLayout()
        }

        // Auto-return to letters after typing a space-like punctuation? No, stay on symbols until space/ABC like iOS.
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
        val selected = ic.getSelectedText(0)
        if (!TextUtils.isEmpty(selected)) {
            ic.commitText("", 1)
        } else {
            // Handle surrogate pairs (emojis!) cleanly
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

    override fun onGlobeTap() {
        language = if (language == KeyboardPrefs.KeyboardLanguage.EN) {
            KeyboardPrefs.KeyboardLanguage.AR
        } else {
            KeyboardPrefs.KeyboardLanguage.EN
        }
        prefs.activeLanguage = language
        page = KeyboardPage.LETTERS
        updateAutoCapitalization()
        refreshThemeAndLayout()
        updateSuggestions()
    }

    override fun onGlobeLongPress() {
        // Opens system Android Input Method Picker (just like iOS long-press globe!)
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.showInputMethodPicker()
    }

    override fun onSpaceTap() {
        val ic = currentInputConnection ?: return
        val now = System.currentTimeMillis()

        // Authentic iOS "." Shortcut: double-tap spacebar inserts ". "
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

        // Apply Text Replacement or Auto-Correction before space (just like iOS!)
        if (!isPasswordField) {
            val wordBefore = getCurrentWordBeforeCursor()
            val replaced = tryCommitReplacementOrAutocorrect()
            if (!replaced && wordBefore.length >= 2) {
                suggestionEngine.learnWord(wordBefore, language)
            }
        }

        ic.commitText(" ", 1)

        // Authentic iOS: pressing Space while on Numbers/Symbols returns to Letters automatically
        if (page != KeyboardPage.LETTERS) {
            page = KeyboardPage.LETTERS
        }
        updateAutoCapitalization()
        refreshThemeAndLayout()
        updateSuggestions()
    }

    override fun onReturnTap() {
        val ic = currentInputConnection ?: return
        if (!isPasswordField) {
            tryCommitReplacementOrAutocorrect()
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

    private fun tryCommitReplacementOrAutocorrect(): Boolean {
        val ic = currentInputConnection ?: return false
        val word = getCurrentWordBeforeCursor()
        if (word.isEmpty()) return false

        val replacement = suggestionEngine.findTextReplacement(word)
        if (replacement != null) {
            ic.deleteSurroundingText(word.length, 0)
            ic.commitText(replacement, 1)
            return true
        }

        if (prefs.autoCorrection && currentSuggestion.centerIsAutoCorrect && !currentSuggestion.center.isNullOrEmpty()) {
            ic.deleteSurroundingText(word.length, 0)
            ic.commitText(currentSuggestion.center, 1)
            return true
        }
        return false
    }

    private fun applySuggestionSlot(slotIndex: Int) {
        val ic = currentInputConnection ?: return
        val chosenRaw = when (slotIndex) {
            0 -> currentSuggestion.left?.removeSurrounding("\"")
            1 -> currentSuggestion.center
            2 -> currentSuggestion.right
            else -> null
        } ?: return
        if (chosenRaw.isEmpty()) return

        onKeyFeedback(false)
        val word = getCurrentWordBeforeCursor()
        if (word.isNotEmpty()) {
            ic.deleteSurroundingText(word.length, 0)
        }
        ic.commitText("$chosenRaw ", 1)
        if (!isPasswordField) {
            suggestionEngine.learnWord(chosenRaw, language)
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

    private fun getCurrentWordBeforeCursor(): String {
        val before = currentInputConnection?.getTextBeforeCursor(40, 0)?.toString().orEmpty()
        if (before.isEmpty()) return ""
        var i = before.length - 1
        while (i >= 0 && (before[i].isLetterOrDigit() || before[i] == '\'' || before[i] == 'ـ')) {
            i--
        }
        return before.substring(i + 1)
    }

    private fun updateSuggestions() {
        if (isPasswordField) {
            currentSuggestion = SuggestionResult()
            updateTopBarDisplay()
            return
        }
        val word = getCurrentWordBeforeCursor()
        currentSuggestion = suggestionEngine.suggest(
            currentWord = word,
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
