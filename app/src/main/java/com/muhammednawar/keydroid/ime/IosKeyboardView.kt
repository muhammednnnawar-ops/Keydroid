package com.muhammednawar.keydroid.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.muhammednawar.keydroid.data.KeyboardPrefs
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class IosKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    interface OnKeyboardActionListener {
        fun onKeyText(text: String)
        fun onShiftTap()
        fun onShiftDoubleTap()
        fun onBackspace()
        fun onBackspaceWord()
        fun onModeSymbols()
        fun onModeLetters()
        fun onModeMoreSymbols()
        fun onGlobeTap()
        fun onGlobeLongPress()
        fun onSpaceTap()
        fun onReturnTap()
        fun onTrackpadMove(dxSteps: Int, dySteps: Int)
        fun onOneHandedSwitch(newMode: KeyboardPrefs.OneHandedMode)
        fun onKeyFeedback(isFunctional: Boolean)
    }

    private data class KeyBox(
        val spec: KeySpec,
        val rect: RectF
    )

    var listener: OnKeyboardActionListener? = null

    private var theme: KeyboardTheme = KeyboardTheme.LIGHT
    private var rows: List<List<KeySpec>> = emptyList()
    private val keyBoxes = ArrayList<KeyBox>(48)

    private var shiftState: ShiftState = ShiftState.OFF
    private var actionKeyBlue: Boolean = false
    private var characterPreviewEnabled: Boolean = true
    private var spacebarTrackpadEnabled: Boolean = true
    private var smartDeleteEnabled: Boolean = true
    private var oneHandedMode: KeyboardPrefs.OneHandedMode = KeyboardPrefs.OneHandedMode.OFF
    private var heightScale: Float = 1.0f

    // One-handed side panel hit rects
    private val oneHandExpandRect = RectF()
    private val oneHandFlipRect = RectF()

    // Touch state
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var activeKey: KeyBox? = null
    private var lastShiftTapTime: Long = 0L

    // Trackpad state
    private var isTrackpadActive = false
    private var trackpadLastX = 0f
    private var trackpadLastY = 0f
    private var trackpadAccumX = 0f
    private var trackpadAccumY = 0f

    // Long-press popup alternates state
    private var alternatesPopup: PopupWindow? = null
    private var alternatesList: List<String> = emptyList()
    private var alternatesSelectedIndex: Int = 0
    private var alternatesViews: List<TextView> = emptyList()
    private var alternatesAnchorX: Float = 0f

    // Floating character preview popup (authentic iOS raised bubble above pressed key)
    private var previewPopup: PopupWindow? = null
    private var previewTextView: TextView? = null

    // Timers
    private val handler = Handler(Looper.getMainLooper())
    private var backspaceStartTime = 0L
    private var isBackspaceRepeating = false

    private val longPressRunnable = Runnable {
        val key = activeKey ?: return@Runnable
        when (key.spec.type) {
            KeyType.SPACE -> {
                if (spacebarTrackpadEnabled) {
                    isTrackpadActive = true
                    dismissPreviewPopup()
                    listener?.onKeyFeedback(true)
                    invalidate()
                }
            }
            KeyType.GLOBE -> {
                dismissPreviewPopup()
                activeKey = null
                listener?.onKeyFeedback(true)
                listener?.onGlobeLongPress()
                invalidate()
            }
            KeyType.CHAR, KeyType.TASHKEEL -> {
                if (key.spec.alternates.size > 1) {
                    dismissPreviewPopup()
                    showAlternatesPopup(key)
                    listener?.onKeyFeedback(true)
                }
            }
            else -> Unit
        }
    }

    private val backspaceRepeatRunnable = object : Runnable {
        override fun run() {
            val key = activeKey
            if (key == null || key.spec.type != KeyType.BACKSPACE) return
            isBackspaceRepeating = true
            val heldMs = System.currentTimeMillis() - backspaceStartTime
            if (smartDeleteEnabled && heldMs > 750L) {
                listener?.onBackspaceWord()
                listener?.onKeyFeedback(true)
                handler.postDelayed(this, 130L)
            } else {
                listener?.onBackspace()
                listener?.onKeyFeedback(true)
                handler.postDelayed(this, 65L)
            }
        }
    }

    // Paints
    private val dp = resources.displayMetrics.density
    private val keyRadius = 5.5f * dp
    private val keyShadowOffset = 1.15f * dp
    private val keyGapX = 5.5f * dp
    private val keyGapY = 10f * dp
    private val sidePad = 3.5f * dp
    private val topPad = 7f * dp
    private val bottomPad = 6f * dp

    private val bgPaint = Paint()
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val funcTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val iconPath = Path()

    fun configure(
        theme: KeyboardTheme,
        rows: List<List<KeySpec>>,
        shiftState: ShiftState,
        actionKeyBlue: Boolean,
        characterPreview: Boolean,
        spacebarTrackpad: Boolean,
        smartDelete: Boolean,
        oneHandedMode: KeyboardPrefs.OneHandedMode,
        heightScale: Float
    ) {
        val heightChanged = this.rows.size != rows.size || this.heightScale != heightScale
        this.theme = theme
        this.rows = rows
        this.shiftState = shiftState
        this.actionKeyBlue = actionKeyBlue
        this.characterPreviewEnabled = characterPreview
        this.spacebarTrackpadEnabled = spacebarTrackpad
        this.smartDeleteEnabled = smartDelete
        this.oneHandedMode = oneHandedMode
        this.heightScale = heightScale

        if (heightChanged) {
            requestLayout()
        }
        computeKeyBoxes(width, height)
        invalidate()
    }

    fun getPreferredHeightPx(): Int {
        val rowCount = max(rows.size, 4)
        val baseRowHeightDp = if (rowCount >= 5) 40f else 44.5f
        val totalDp = topPad / dp + bottomPad / dp + rowCount * baseRowHeightDp + (rowCount - 1) * (keyGapY / dp)
        return (totalDp * heightScale * dp).toInt()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val desiredH = getPreferredHeightPx()
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeKeyBoxes(w, h)
    }

    private fun computeKeyBoxes(w: Int, h: Int) {
        keyBoxes.clear()
        oneHandExpandRect.setEmpty()
        oneHandFlipRect.setEmpty()
        if (w <= 0 || h <= 0 || rows.isEmpty()) return

        var areaLeft = sidePad
        var areaRight = w - sidePad

        if (oneHandedMode != KeyboardPrefs.OneHandedMode.OFF) {
            val sideStripW = w * 0.17f
            if (oneHandedMode == KeyboardPrefs.OneHandedMode.LEFT) {
                areaRight = w - sideStripW
                val cx = areaRight + sideStripW / 2f
                oneHandExpandRect.set(cx - 22 * dp, h * 0.25f, cx + 22 * dp, h * 0.48f)
                oneHandFlipRect.set(cx - 22 * dp, h * 0.52f, cx + 22 * dp, h * 0.75f)
            } else {
                areaLeft = sideStripW
                val cx = sideStripW / 2f
                oneHandExpandRect.set(cx - 22 * dp, h * 0.25f, cx + 22 * dp, h * 0.48f)
                oneHandFlipRect.set(cx - 22 * dp, h * 0.52f, cx + 22 * dp, h * 0.75f)
            }
        }

        val areaW = areaRight - areaLeft
        val rowCount = rows.size
        val availH = h - topPad - bottomPad - keyGapY * (rowCount - 1)
        val rowH = availH / rowCount

        for (rIndex in rows.indices) {
            val row = rows[rIndex]
            if (row.isEmpty()) continue
            val rowTop = topPad + rIndex * (rowH + keyGapY)
            val rowBottom = rowTop + rowH

            // Authentic iOS Row 2 (ASDFGHJKL) inset by half a key width on English QWERTY
            val isEnHomeRow = row.size == 9 && row.all { it.type == KeyType.CHAR }
            val rowInset = if (isEnHomeRow) areaW * 0.05f else 0f
            val effectiveLeft = areaLeft + rowInset
            val effectiveWidth = areaW - rowInset * 2f

            // Tighter gap when row has 11+ Arabic keys so keys stay roomy
            val gap = if (row.size >= 11) 3.4f * dp else keyGapX
            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()
            val totalGaps = gap * (row.size - 1)
            val unitW = (effectiveWidth - totalGaps) / totalWeight

            var x = effectiveLeft
            for (spec in row) {
                val kw = unitW * spec.weight
                keyBoxes.add(KeyBox(spec, RectF(x, rowTop, x + kw, rowBottom)))
                x += kw + gap
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        bgPaint.color = theme.keyboardBg
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        for (box in keyBoxes) {
            drawKey(canvas, box)
        }

        if (oneHandedMode != KeyboardPrefs.OneHandedMode.OFF) {
            drawOneHandedControls(canvas)
        }
    }

    private fun drawKey(canvas: Canvas, box: KeyBox) {
        val spec = box.spec
        val rect = box.rect
        val isPressed = (activeKey === box && !isTrackpadActive)

        val bgColor = when {
            spec.type == KeyType.RETURN && actionKeyBlue ->
                if (isPressed) theme.actionKeyPressedBg else theme.actionKeyBg
            spec.type == KeyType.SHIFT && shiftState != ShiftState.OFF ->
                theme.shiftActiveBg
            spec.isFunctional ->
                if (isPressed) theme.funcKeyPressedBg else theme.funcKeyBg
            else ->
                if (isPressed) theme.keyPressedBg else theme.keyBg
        }

        // Authentic iOS bottom 1dp key shadow
        shadowPaint.color = theme.keyShadow
        canvas.drawRoundRect(
            rect.left,
            rect.top + keyShadowOffset,
            rect.right,
            rect.bottom + keyShadowOffset,
            keyRadius,
            keyRadius,
            shadowPaint
        )

        // Keycap body
        keyPaint.color = bgColor
        canvas.drawRoundRect(rect, keyRadius, keyRadius, keyPaint)

        // When Spacebar Trackpad mode is active, dim all labels cleanly just like iOS!
        val contentAlpha = if (isTrackpadActive) 55 else 255

        val cx = rect.centerX()
        val cy = rect.centerY()

        when (spec.type) {
            KeyType.SHIFT -> drawShiftIcon(canvas, cx, cy, contentAlpha)
            KeyType.BACKSPACE -> drawBackspaceIcon(canvas, cx, cy, contentAlpha)
            KeyType.GLOBE -> drawGlobeIcon(canvas, cx, cy, contentAlpha)
            else -> {
                val isActionBlue = (spec.type == KeyType.RETURN && actionKeyBlue)
                val paint = if (spec.isFunctional || spec.type == KeyType.SPACE) funcTextPaint else textPaint
                paint.color = if (isActionBlue) theme.actionKeyText else theme.keyText
                paint.alpha = contentAlpha
                paint.textSize = when {
                    spec.type == KeyType.SPACE -> 15.5f * dp
                    spec.type == KeyType.RETURN -> 15.5f * dp
                    spec.type == KeyType.MODE_SYMBOLS || spec.type == KeyType.MODE_LETTERS || spec.type == KeyType.MODE_MORE_SYMBOLS -> 15f * dp
                    spec.label.length > 2 -> 14f * dp
                    else -> 21.5f * dp
                }
                val baseline = cy - (paint.descent() + paint.ascent()) / 2f
                canvas.drawText(spec.label, cx, baseline, paint)

                // Subtle dot indicator on keys with alternate characters? Pure iOS keeps keys super clean without clutter.
            }
        }
    }

    private fun drawShiftIcon(canvas: Canvas, cx: Float, cy: Float, alpha: Int) {
        val s = 8.5f * dp
        iconPath.reset()
        iconPath.moveTo(cx, cy - s)
        iconPath.lineTo(cx + s, cy + 0.5f * dp)
        iconPath.lineTo(cx + s * 0.45f, cy + 0.5f * dp)
        iconPath.lineTo(cx + s * 0.45f, cy + s * 0.72f)
        iconPath.lineTo(cx - s * 0.45f, cy + s * 0.72f)
        iconPath.lineTo(cx - s * 0.45f, cy + 0.5f * dp)
        iconPath.lineTo(cx - s, cy + 0.5f * dp)
        iconPath.close()

        val color = if (shiftState != ShiftState.OFF) theme.shiftActiveTint else theme.keyText
        if (shiftState == ShiftState.OFF) {
            iconStrokePaint.color = color
            iconStrokePaint.alpha = alpha
            iconStrokePaint.strokeWidth = 1.7f * dp
            canvas.drawPath(iconPath, iconStrokePaint)
        } else {
            iconFillPaint.color = color
            iconFillPaint.alpha = alpha
            canvas.drawPath(iconPath, iconFillPaint)
            if (shiftState == ShiftState.CAPS_LOCK) {
                // Authentic iOS Caps Lock underline bar beneath arrow
                canvas.drawRoundRect(
                    cx - s * 0.45f,
                    cy + s * 0.95f,
                    cx + s * 0.45f,
                    cy + s * 1.18f,
                    1f * dp,
                    1f * dp,
                    iconFillPaint
                )
            }
        }
    }

    private fun drawBackspaceIcon(canvas: Canvas, cx: Float, cy: Float, alpha: Int) {
        val w = 10.5f * dp
        val h = 7.2f * dp
        iconPath.reset()
        iconPath.moveTo(cx - w, cy)
        iconPath.lineTo(cx - w * 0.42f, cy - h)
        iconPath.lineTo(cx + w * 0.88f, cy - h)
        iconPath.lineTo(cx + w * 0.88f, cy + h)
        iconPath.lineTo(cx - w * 0.42f, cy + h)
        iconPath.close()

        iconStrokePaint.color = theme.keyText
        iconStrokePaint.alpha = alpha
        iconStrokePaint.strokeWidth = 1.65f * dp
        canvas.drawPath(iconPath, iconStrokePaint)

        // X inside backspace
        val xSize = 3.1f * dp
        val xCx = cx + 1.8f * dp
        canvas.drawLine(xCx - xSize, cy - xSize, xCx + xSize, cy + xSize, iconStrokePaint)
        canvas.drawLine(xCx + xSize, cy - xSize, xCx - xSize, cy + xSize, iconStrokePaint)
    }

    private fun drawGlobeIcon(canvas: Canvas, cx: Float, cy: Float, alpha: Int) {
        val r = 9.5f * dp
        iconStrokePaint.color = theme.keyText
        iconStrokePaint.alpha = alpha
        iconStrokePaint.strokeWidth = 1.45f * dp

        canvas.drawCircle(cx, cy, r, iconStrokePaint)
        canvas.drawOval(cx - r * 0.48f, cy - r, cx + r * 0.48f, cy + r, iconStrokePaint)
        canvas.drawLine(cx - r, cy, cx + r, cy, iconStrokePaint)
        canvas.drawLine(cx - r * 0.86f, cy - r * 0.46f, cx + r * 0.86f, cy - r * 0.46f, iconStrokePaint)
        canvas.drawLine(cx - r * 0.86f, cy + r * 0.46f, cx + r * 0.86f, cy + r * 0.46f, iconStrokePaint)
    }

    private fun drawOneHandedControls(canvas: Canvas) {
        iconStrokePaint.color = theme.keySecondaryText
        iconStrokePaint.alpha = 220
        iconStrokePaint.strokeWidth = 2.2f * dp

        // Expand back to full width icon
        val ex = oneHandExpandRect.centerX()
        val ey = oneHandExpandRect.centerY()
        val s = 7f * dp
        if (oneHandedMode == KeyboardPrefs.OneHandedMode.LEFT) {
            // Arrow pointing right to expand
            canvas.drawLine(ex - s, ey, ex + s, ey, iconStrokePaint)
            canvas.drawLine(ex + s * 0.3f, ey - s * 0.6f, ex + s, ey, iconStrokePaint)
            canvas.drawLine(ex + s * 0.3f, ey + s * 0.6f, ex + s, ey, iconStrokePaint)
        } else {
            // Arrow pointing left to expand
            canvas.drawLine(ex - s, ey, ex + s, ey, iconStrokePaint)
            canvas.drawLine(ex - s * 0.3f, ey - s * 0.6f, ex - s, ey, iconStrokePaint)
            canvas.drawLine(ex - s * 0.3f, ey + s * 0.6f, ex - s, ey, iconStrokePaint)
        }

        // Flip side icon
        val fx = oneHandFlipRect.centerX()
        val fy = oneHandFlipRect.centerY()
        funcTextPaint.color = theme.keySecondaryText
        funcTextPaint.alpha = 220
        funcTextPaint.textSize = 18f * dp
        val label = if (oneHandedMode == KeyboardPrefs.OneHandedMode.LEFT) "⇥" else "⇤"
        val baseline = fy - (funcTextPaint.descent() + funcTextPaint.ascent()) / 2f
        canvas.drawText(label, fx, baseline, funcTextPaint)
    }

    private fun findKeyAt(x: Float, y: Float): KeyBox? {
        for (box in keyBoxes) {
            if (box.rect.contains(x, y)) return box
        }
        // Nearest key within small margin (makes fast iOS typing forgiving)
        var best: KeyBox? = null
        var bestDist = 28f * dp
        for (box in keyBoxes) {
            val dx = when {
                x < box.rect.left -> box.rect.left - x
                x > box.rect.right -> x - box.rect.right
                else -> 0f
            }
            val dy = when {
                y < box.rect.top -> box.rect.top - y
                y > box.rect.bottom -> y - box.rect.bottom
                else -> 0f
            }
            val dist = dx + dy
            if (dist < bestDist) {
                bestDist = dist
                best = box
            }
        }
        return best
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val index = event.actionIndex
        val pointerId = event.getPointerId(index)

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.x
                val y = event.y
                if (handleOneHandedTap(x, y)) return true

                activePointerId = pointerId
                startKeyPress(findKeyAt(x, y), x, y)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // Fast multi-touch rollover: commit currently held character immediately and switch to new finger!
                if (!isTrackpadActive && alternatesPopup == null) {
                    val prev = activeKey
                    if (prev != null && prev.spec.type == KeyType.CHAR) {
                        commitKey(prev)
                    }
                    cancelTimersAndPopups()
                    activePointerId = pointerId
                    val x = event.getX(index)
                    val y = event.getY(index)
                    startKeyPress(findKeyAt(x, y), x, y)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                val pIndex = event.findPointerIndex(activePointerId)
                if (pIndex < 0) return true
                val x = event.getX(pIndex)
                val y = event.getY(pIndex)

                if (isTrackpadActive) {
                    val dx = x - trackpadLastX
                    val dy = y - trackpadLastY
                    trackpadLastX = x
                    trackpadLastY = y
                    trackpadAccumX += dx
                    trackpadAccumY += dy
                    val stepX = 14f * dp
                    val stepY = 26f * dp
                    val stepsX = (trackpadAccumX / stepX).toInt()
                    val stepsY = (trackpadAccumY / stepY).toInt()
                    if (stepsX != 0 || stepsY != 0) {
                        trackpadAccumX -= stepsX * stepX
                        trackpadAccumY -= stepsY * stepY
                        listener?.onTrackpadMove(stepsX, stepsY)
                    }
                    return true
                }

                if (alternatesPopup != null) {
                    updateAlternatesSelection(x)
                    return true
                }

                val current = activeKey
                if (current != null && current.spec.type == KeyType.CHAR) {
                    val hovered = findKeyAt(x, y)
                    if (hovered != null && hovered !== current && hovered.spec.type == KeyType.CHAR) {
                        handler.removeCallbacks(longPressRunnable)
                        activeKey = hovered
                        showPreviewPopup(hovered)
                        if (hovered.spec.alternates.size > 1) {
                            handler.postDelayed(longPressRunnable, LONG_PRESS_DELAY_MS)
                        }
                        invalidate()
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (pointerId != activePointerId) return true
                finishTouch()
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelTimersAndPopups()
                activeKey = null
                activePointerId = MotionEvent.INVALID_POINTER_ID
                isTrackpadActive = false
                invalidate()
            }
        }
        return true
    }

    private fun handleOneHandedTap(x: Float, y: Float): Boolean {
        if (oneHandedMode == KeyboardPrefs.OneHandedMode.OFF) return false
        if (oneHandExpandRect.contains(x, y)) {
            listener?.onKeyFeedback(true)
            listener?.onOneHandedSwitch(KeyboardPrefs.OneHandedMode.OFF)
            return true
        }
        if (oneHandFlipRect.contains(x, y)) {
            listener?.onKeyFeedback(true)
            val flipped = if (oneHandedMode == KeyboardPrefs.OneHandedMode.LEFT) {
                KeyboardPrefs.OneHandedMode.RIGHT
            } else {
                KeyboardPrefs.OneHandedMode.LEFT
            }
            listener?.onOneHandedSwitch(flipped)
            return true
        }
        return false
    }

    private fun startKeyPress(key: KeyBox?, x: Float, y: Float) {
        activeKey = key
        isTrackpadActive = false
        isBackspaceRepeating = false
        trackpadLastX = x
        trackpadLastY = y
        trackpadAccumX = 0f
        trackpadAccumY = 0f

        if (key == null) return

        listener?.onKeyFeedback(key.spec.isFunctional)

        when (key.spec.type) {
            KeyType.CHAR, KeyType.TASHKEEL -> {
                showPreviewPopup(key)
                if (key.spec.alternates.size > 1) {
                    handler.postDelayed(longPressRunnable, LONG_PRESS_DELAY_MS)
                }
            }
            KeyType.BACKSPACE -> {
                backspaceStartTime = System.currentTimeMillis()
                listener?.onBackspace()
                handler.postDelayed(backspaceRepeatRunnable, 360L)
            }
            KeyType.SPACE -> {
                if (spacebarTrackpadEnabled) {
                    handler.postDelayed(longPressRunnable, TRACKPAD_HOLD_MS)
                }
            }
            KeyType.GLOBE -> {
                handler.postDelayed(longPressRunnable, LONG_PRESS_DELAY_MS)
            }
            else -> Unit
        }
        invalidate()
    }

    private fun finishTouch() {
        val key = activeKey
        val hadTrackpad = isTrackpadActive
        val selectedAlt = if (alternatesPopup != null && alternatesList.isNotEmpty()) {
            alternatesList[alternatesSelectedIndex.coerceIn(0, alternatesList.lastIndex)]
        } else {
            null
        }

        cancelTimersAndPopups()
        activeKey = null
        activePointerId = MotionEvent.INVALID_POINTER_ID
        isTrackpadActive = false

        when {
            hadTrackpad -> Unit
            selectedAlt != null -> listener?.onKeyText(selectedAlt)
            key != null -> commitKey(key)
        }
        invalidate()
    }

    private fun commitKey(key: KeyBox) {
        when (key.spec.type) {
            KeyType.CHAR, KeyType.TASHKEEL -> listener?.onKeyText(key.spec.output)
            KeyType.SHIFT -> {
                val now = System.currentTimeMillis()
                if (now - lastShiftTapTime < DOUBLE_TAP_MS) {
                    lastShiftTapTime = 0L
                    listener?.onShiftDoubleTap()
                } else {
                    lastShiftTapTime = now
                    listener?.onShiftTap()
                }
            }
            KeyType.BACKSPACE -> {
                // Initial tap already fired in ACTION_DOWN for instant iOS responsiveness
            }
            KeyType.MODE_SYMBOLS -> listener?.onModeSymbols()
            KeyType.MODE_LETTERS -> listener?.onModeLetters()
            KeyType.MODE_MORE_SYMBOLS -> listener?.onModeMoreSymbols()
            KeyType.GLOBE -> listener?.onGlobeTap()
            KeyType.SPACE -> listener?.onSpaceTap()
            KeyType.RETURN -> listener?.onReturnTap()
            KeyType.EMOJI -> Unit
        }
    }

    private fun showPreviewPopup(key: KeyBox) {
        if (!characterPreviewEnabled) return
        if (key.spec.type != KeyType.CHAR && key.spec.type != KeyType.TASHKEEL) return
        if (windowToken == null) return

        val popupW = max((key.rect.width() * 1.42f).toInt(), (44 * dp).toInt())
        val popupH = (key.rect.height() * 1.48f).toInt()

        val tv = previewTextView ?: TextView(context).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            elevation = 8f * dp
            previewTextView = this
        }
        tv.text = key.spec.label
        tv.setTextColor(theme.keyText)
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (key.spec.label.length > 2) 18f else 28f)
        tv.background = GradientDrawable().apply {
            setColor(theme.popupBg)
            cornerRadius = 8f * dp
            setStroke((0.8f * dp).toInt(), theme.popupStroke)
        }

        val popup = previewPopup ?: PopupWindow(tv, popupW, popupH, false).apply {
            isTouchable = false
            isClippingEnabled = false
            previewPopup = this
        }
        popup.width = popupW
        popup.height = popupH

        val loc = IntArray(2)
        getLocationInWindow(loc)
        val rawX = loc[0] + key.rect.centerX() - popupW / 2f
        val clampedX = rawX.coerceIn(loc[0] + 4f * dp, loc[0] + width - popupW - 4f * dp)
        val y = loc[1] + key.rect.top - popupH - 6f * dp

        if (popup.isShowing) {
            popup.update(clampedX.toInt(), y.toInt(), popupW, popupH)
        } else {
            runCatching {
                popup.showAtLocation(this, Gravity.NO_GRAVITY, clampedX.toInt(), y.toInt())
            }
        }
    }

    private fun dismissPreviewPopup() {
        runCatching { previewPopup?.dismiss() }
    }

    private fun showAlternatesPopup(key: KeyBox) {
        if (windowToken == null) return
        val alts = key.spec.alternates
        if (alts.isEmpty()) return

        alternatesList = alts
        alternatesSelectedIndex = 0
        alternatesAnchorX = key.rect.centerX()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding((4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(theme.popupBg)
                cornerRadius = 10f * dp
                setStroke((1f * dp).toInt(), theme.popupStroke)
            }
            elevation = 10f * dp
        }

        val itemW = (34 * dp).toInt()
        val itemH = (42 * dp).toInt()
        val views = ArrayList<TextView>(alts.size)

        for (i in alts.indices) {
            val tv = TextView(context).apply {
                text = alts[i]
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (alts[i].length > 2) 13f else 20f)
                layoutParams = LinearLayout.LayoutParams(
                    if (alts[i].length > 2) (48 * dp).toInt() else itemW,
                    itemH
                )
            }
            views.add(tv)
            container.addView(tv)
        }
        alternatesViews = views
        styleAlternatesViews()

        container.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(itemH + (12 * dp).toInt(), MeasureSpec.AT_MOST)
        )
        val popupW = container.measuredWidth
        val popupH = container.measuredHeight

        val popup = PopupWindow(container, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            isTouchable = false
            isClippingEnabled = false
        }
        alternatesPopup = popup

        val loc = IntArray(2)
        getLocationInWindow(loc)
        val rawX = loc[0] + key.rect.centerX() - popupW / 2f
        val clampedX = rawX.coerceIn(loc[0] + 6f * dp, loc[0] + width - popupW - 6f * dp)
        val y = loc[1] + key.rect.top - popupH - 10f * dp

        runCatching {
            popup.showAtLocation(this, Gravity.NO_GRAVITY, clampedX.toInt(), y.toInt())
        }
    }

    private fun updateAlternatesSelection(touchX: Float) {
        if (alternatesList.isEmpty()) return
        val delta = touchX - alternatesAnchorX
        val step = 30f * dp
        val shiftSteps = (delta / step).toInt()
        val newIndex = shiftSteps.coerceIn(0, alternatesList.lastIndex)
        if (newIndex != alternatesSelectedIndex) {
            alternatesSelectedIndex = newIndex
            styleAlternatesViews()
            listener?.onKeyFeedback(false)
        }
    }

    private fun styleAlternatesViews() {
        for (i in alternatesViews.indices) {
            val tv = alternatesViews[i]
            val selected = (i == alternatesSelectedIndex)
            if (selected) {
                tv.setTextColor(theme.popupHighlightText)
                tv.background = GradientDrawable().apply {
                    setColor(theme.popupHighlightBg)
                    cornerRadius = 6f * dp
                }
            } else {
                tv.setTextColor(theme.keyText)
                tv.background = null
            }
        }
    }

    private fun dismissAlternatesPopup() {
        runCatching { alternatesPopup?.dismiss() }
        alternatesPopup = null
        alternatesList = emptyList()
        alternatesViews = emptyList()
    }

    fun cancelTimersAndPopups() {
        handler.removeCallbacks(longPressRunnable)
        handler.removeCallbacks(backspaceRepeatRunnable)
        dismissPreviewPopup()
        dismissAlternatesPopup()
    }

    override fun onDetachedFromWindow() {
        cancelTimersAndPopups()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val LONG_PRESS_DELAY_MS = 380L
        private const val TRACKPAD_HOLD_MS = 340L
        private const val DOUBLE_TAP_MS = 320L
    }
}
