package com.muhammednawar.keydroid.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.muhammednawar.keydroid.data.KeyboardPrefs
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
        fun onEmojiTap()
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

    private var theme: KeyboardTheme = KeyboardTheme.DARK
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

    // Crash-free Canvas-drawn Alternates / Tashkeel Overlay Pill (exact match to iOS screenshot 2!)
    private var alternatesActive = false
    private var alternatesSourceKey: KeyBox? = null
    private var alternatesRawList: List<String> = emptyList()
    private var alternatesDisplayList: List<String> = emptyList()
    private var alternatesSelectedIndex: Int = 0
    private val alternatesBarRect = RectF()
    private val alternatesItemRects = ArrayList<RectF>()

    // Timers
    private val handler = Handler(Looper.getMainLooper())
    private var backspaceStartTime = 0L

    private val longPressRunnable = Runnable {
        val key = activeKey ?: return@Runnable
        when (key.spec.type) {
            KeyType.SPACE -> {
                if (spacebarTrackpadEnabled) {
                    isTrackpadActive = true
                    listener?.onKeyFeedback(true)
                    invalidate()
                }
            }
            KeyType.GLOBE -> {
                activeKey = null
                listener?.onKeyFeedback(true)
                listener?.onGlobeLongPress()
                invalidate()
            }
            KeyType.CHAR, KeyType.TASHKEEL -> {
                if (key.spec.alternates.size > 1) {
                    openAlternatesOverlay(key)
                    listener?.onKeyFeedback(true)
                    invalidate()
                }
            }
            else -> Unit
        }
    }

    private val backspaceRepeatRunnable = object : Runnable {
        override fun run() {
            val key = activeKey
            if (key == null || key.spec.type != KeyType.BACKSPACE) return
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

    // Geometry constants matching modern iOS 26 keyboard screenshots
    private val dp = resources.displayMetrics.density
    private val keyRadius = 9.5f * dp
    private val keyShadowOffset = 0.9f * dp
    private val keyGapX = 5.5f * dp
    private val keyGapY = 10f * dp
    private val sidePad = 4f * dp
    private val topPad = 6f * dp
    private val bottomPad = 4f * dp

    // Paints
    private val bgPaint = Paint()
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * dp
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val funcTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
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
    private val tempRect = RectF()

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

        // Precompute 11-column Arabic letter width so Row 3 (9 keys + gap + Backspace) aligns exactly like Screenshot 1
        val arGap = 3.8f * dp
        val ar11KeyW = (areaW - arGap * 10f) / 11f

        for (rIndex in rows.indices) {
            val row = rows[rIndex]
            if (row.isEmpty()) continue
            val rowTop = topPad + rIndex * (rowH + keyGapY)
            val rowBottom = rowTop + rowH

            // Check if this is iOS Standard Arabic Row 3: 9 CHAR keys + BACKSPACE
            val isIosArabicRow3 = row.size == 10 &&
                row.last().type == KeyType.BACKSPACE &&
                row.dropLast(1).all { it.type == KeyType.CHAR }

            if (isIosArabicRow3) {
                var x = areaLeft
                for (i in 0 until 9) {
                    keyBoxes.add(KeyBox(row[i], RectF(x, rowTop, x + ar11KeyW, rowBottom)))
                    x += ar11KeyW + arGap
                }
                // Authentic iOS clean gap before Backspace aligned flush right
                val bsWidth = max(ar11KeyW * 1.48f, 44f * dp)
                val bsLeft = max(x + arGap, areaRight - bsWidth)
                keyBoxes.add(KeyBox(row[9], RectF(bsLeft, rowTop, areaRight, rowBottom)))
                continue
            }

            // Authentic iOS English Row 2 (ASDFGHJKL) inset by half a key width
            val isEnHomeRow = row.size == 9 && row.all { it.type == KeyType.CHAR }
            val rowInset = if (isEnHomeRow) areaW * 0.05f else 0f
            val effectiveLeft = areaLeft + rowInset
            val effectiveWidth = areaW - rowInset * 2f

            val gap = if (row.size >= 11) arGap else keyGapX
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

        // Draw overlays last so they sit crisply above all keys with zero PopupWindow crashes
        if (alternatesActive) {
            drawAlternatesOverlay(canvas)
        } else if (characterPreviewEnabled && !isTrackpadActive) {
            val k = activeKey
            if (k != null && (k.spec.type == KeyType.CHAR || k.spec.type == KeyType.TASHKEEL)) {
                drawCharacterPreviewOverlay(canvas, k)
            }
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
                if (theme.isDark) theme.shiftActiveBg else theme.shiftActiveBg
            spec.isFunctional ->
                if (isPressed) theme.funcKeyPressedBg else theme.funcKeyBg
            else ->
                if (isPressed) theme.keyPressedBg else theme.keyBg
        }

        // Subtle key drop shadow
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

        val contentAlpha = if (isTrackpadActive) 50 else 255
        val cx = rect.centerX()
        val cy = rect.centerY()

        when (spec.type) {
            KeyType.SHIFT -> drawShiftIcon(canvas, cx, cy, contentAlpha)
            KeyType.BACKSPACE -> drawBackspaceIcon(canvas, cx, cy, contentAlpha)
            KeyType.GLOBE -> drawGlobeIcon(canvas, cx, cy, contentAlpha)
            KeyType.EMOJI -> drawEmojiFaceIcon(canvas, cx, cy, contentAlpha, bgColor)
            KeyType.SPACE -> {
                // Authentic iOS 26 subtle corner language badge ("ع" or "A") in bottom-right of Spacebar
                val badge = spec.spaceCornerBadge
                if (!badge.isNullOrEmpty()) {
                    badgePaint.color = theme.spaceBadgeText
                    badgePaint.alpha = contentAlpha
                    badgePaint.textSize = 12.5f * dp
                    canvas.drawText(badge, rect.right - 8f * dp, rect.bottom - 5.5f * dp, badgePaint)
                }
            }
            KeyType.RETURN -> {
                if (actionKeyBlue) {
                    funcTextPaint.color = theme.actionKeyText
                    funcTextPaint.alpha = contentAlpha
                    funcTextPaint.textSize = 15.5f * dp
                    val baseline = cy - (funcTextPaint.descent() + funcTextPaint.ascent()) / 2f
                    canvas.drawText(spec.label, cx, baseline, funcTextPaint)
                } else {
                    // Authentic iOS sleek return arrow icon ↵ (Screenshots 1, 4, 5, 6, 7, 8)
                    drawReturnArrowIcon(canvas, cx, cy, contentAlpha)
                }
            }
            else -> {
                val paint = if (spec.isFunctional) funcTextPaint else textPaint
                paint.color = theme.keyText
                paint.alpha = contentAlpha
                paint.textSize = when {
                    spec.type == KeyType.TASHKEEL -> 22f * dp
                    spec.type == KeyType.MODE_SYMBOLS || spec.type == KeyType.MODE_LETTERS || spec.type == KeyType.MODE_MORE_SYMBOLS -> 15.5f * dp
                    spec.label.length > 2 -> 14f * dp
                    else -> 21.5f * dp
                }
                val baseline = cy - (paint.descent() + paint.ascent()) / 2f
                canvas.drawText(spec.label, cx, baseline, paint)
            }
        }
    }

    private fun drawCharacterPreviewOverlay(canvas: Canvas, key: KeyBox) {
        val bubbleW = max(key.rect.width() * 1.48f, 44f * dp)
        val bubbleH = key.rect.height() * 1.28f
        val left = (key.rect.centerX() - bubbleW / 2f).coerceIn(4f * dp, max(4f * dp, width - bubbleW - 4f * dp))
        val top = max(2f * dp, key.rect.top - bubbleH - 4f * dp)
        tempRect.set(left, top, left + bubbleW, top + bubbleH)

        shadowPaint.color = theme.keyShadow
        canvas.drawRoundRect(
            tempRect.left,
            tempRect.top + 2f * dp,
            tempRect.right,
            tempRect.bottom + 2f * dp,
            12f * dp,
            12f * dp,
            shadowPaint
        )

        keyPaint.color = theme.popupBg
        canvas.drawRoundRect(tempRect, 12f * dp, 12f * dp, keyPaint)

        strokePaint.color = theme.popupStroke
        canvas.drawRoundRect(tempRect, 12f * dp, 12f * dp, strokePaint)

        textPaint.color = theme.keyText
        textPaint.alpha = 255
        textPaint.textSize = if (key.spec.label.length > 2) 16f * dp else 28f * dp
        val baseline = tempRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(key.spec.label, tempRect.centerX(), baseline, textPaint)
    }

    /**
     * Exact iOS 26 translucent pill overlay drawn directly on Canvas (matches Screenshot 2 pixel-for-pixel!).
     * Clamps cleanly within [6dp, width - 6dp] so it can NEVER throw or overflow on 360dp devices.
     */
    private fun drawAlternatesOverlay(canvas: Canvas) {
        if (alternatesDisplayList.isEmpty()) return

        val barRadius = min(alternatesBarRect.height() / 2f, 22f * dp)

        // Soft drop shadow
        shadowPaint.color = theme.keyShadow
        canvas.drawRoundRect(
            alternatesBarRect.left,
            alternatesBarRect.top + 3f * dp,
            alternatesBarRect.right,
            alternatesBarRect.bottom + 3f * dp,
            barRadius,
            barRadius,
            shadowPaint
        )

        // Pill body
        keyPaint.color = theme.popupBg
        canvas.drawRoundRect(alternatesBarRect, barRadius, barRadius, keyPaint)

        strokePaint.color = theme.popupStroke
        canvas.drawRoundRect(alternatesBarRect, barRadius, barRadius, strokePaint)

        for (i in alternatesDisplayList.indices) {
            if (i >= alternatesItemRects.size) break
            val cell = alternatesItemRects[i]
            val selected = (i == alternatesSelectedIndex)
            if (selected) {
                keyPaint.color = theme.popupHighlightBg
                canvas.drawRoundRect(
                    cell.left + 1.5f * dp,
                    cell.top + 4f * dp,
                    cell.right - 1.5f * dp,
                    cell.bottom - 4f * dp,
                    9f * dp,
                    9f * dp,
                    keyPaint
                )
            }

            val label = alternatesDisplayList[i]
            textPaint.color = if (selected) theme.popupHighlightText else theme.keyText
            textPaint.alpha = 255
            textPaint.textSize = when {
                label.length > 2 -> 13f * dp
                alternatesDisplayList.size >= 10 -> 19.5f * dp
                else -> 21.5f * dp
            }
            val baseline = cell.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(label, cell.centerX(), baseline, textPaint)
        }
    }

    private fun openAlternatesOverlay(key: KeyBox) {
        val raw = key.spec.alternates
        if (raw.isEmpty() || width <= 0) return

        alternatesActive = true
        alternatesSourceKey = key
        alternatesRawList = raw
        alternatesDisplayList = if (key.spec.type == KeyType.TASHKEEL) {
            raw.map { KeyboardLayouts.formatDiacriticForDisplay(it) }
        } else {
            raw
        }
        alternatesSelectedIndex = key.spec.defaultAlternateIndex.coerceIn(0, raw.lastIndex)

        val count = raw.size
        val hMargin = 6f * dp
        val maxBarW = max(60f * dp, width - hMargin * 2f)
        val barPadX = 8f * dp
        val idealItemW = if (raw.any { it.length > 2 }) 48f * dp else 34f * dp

        // For large sets (like the 11 Tashkeel marks), span cleanly across the full keyboard width just like Screenshot 2!
        val desiredBarW = if (count >= 9) maxBarW else min(maxBarW, count * idealItemW + barPadX * 2f)
        val barH = max(50f * dp, key.rect.height() * 1.24f)

        val maxLeft = max(hMargin, width - desiredBarW - hMargin)
        val anchorLeft = key.rect.centerX() - desiredBarW * ((alternatesSelectedIndex + 0.5f) / count)
        val barLeft = anchorLeft.coerceIn(hMargin, maxLeft)
        val barTop = max(4f * dp, key.rect.top - barH - 6f * dp)

        alternatesBarRect.set(barLeft, barTop, barLeft + desiredBarW, barTop + barH)

        alternatesItemRects.clear()
        val innerW = desiredBarW - barPadX * 2f
        val cellW = innerW / count
        for (i in 0 until count) {
            val cxLeft = barLeft + barPadX + i * cellW
            alternatesItemRects.add(RectF(cxLeft, barTop, cxLeft + cellW, barTop + barH))
        }
    }

    private fun updateAlternatesSelection(touchX: Float) {
        if (!alternatesActive || alternatesItemRects.isEmpty()) return
        // Hit-test directly against each cell center for instant finger-tracking precision!
        var bestIdx = alternatesSelectedIndex
        var bestDist = Float.MAX_VALUE
        for (i in alternatesItemRects.indices) {
            val d = kotlin.math.abs(touchX - alternatesItemRects[i].centerX())
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        if (bestIdx != alternatesSelectedIndex) {
            alternatesSelectedIndex = bestIdx
            listener?.onKeyFeedback(false)
            invalidate()
        }
    }

    private fun dismissAlternatesOverlay() {
        alternatesActive = false
        alternatesSourceKey = null
        alternatesRawList = emptyList()
        alternatesDisplayList = emptyList()
        alternatesItemRects.clear()
    }

    // ==================== Crisp Custom iOS Vector Icons ====================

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
                canvas.drawRoundRect(
                    cx - s * 0.48f,
                    cy + s * 0.96f,
                    cx + s * 0.48f,
                    cy + s * 1.22f,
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

        val xSize = 3.0f * dp
        val xCx = cx + 1.8f * dp
        canvas.drawLine(xCx - xSize, cy - xSize, xCx + xSize, cy + xSize, iconStrokePaint)
        canvas.drawLine(xCx + xSize, cy - xSize, xCx - xSize, cy + xSize, iconStrokePaint)
    }

    private fun drawEmojiFaceIcon(canvas: Canvas, cx: Float, cy: Float, alpha: Int, keyBgColor: Int) {
        val r = 9.5f * dp
        // Filled circular smiling face matching Screenshots 1, 4, 5, 6, 7, 8!
        iconFillPaint.color = theme.keyText
        iconFillPaint.alpha = alpha
        canvas.drawCircle(cx, cy, r, iconFillPaint)

        // Cut-out eyes and grin in key background color
        iconFillPaint.color = keyBgColor
        iconFillPaint.alpha = 255
        canvas.drawCircle(cx - r * 0.34f, cy - r * 0.18f, 1.45f * dp, iconFillPaint)
        canvas.drawCircle(cx + r * 0.34f, cy - r * 0.18f, 1.45f * dp, iconFillPaint)

        // Grinning mouth arc
        tempRect.set(cx - r * 0.56f, cy - r * 0.18f, cx + r * 0.56f, cy + r * 0.62f)
        iconPath.reset()
        iconPath.arcTo(tempRect, 10f, 160f, true)
        iconPath.close()
        canvas.drawPath(iconPath, iconFillPaint)
    }

    private fun drawReturnArrowIcon(canvas: Canvas, cx: Float, cy: Float, alpha: Int) {
        val color = theme.keySecondaryText
        iconStrokePaint.color = color
        iconStrokePaint.alpha = alpha
        iconStrokePaint.strokeWidth = 1.9f * dp

        val w = 9.5f * dp
        val h = 4.5f * dp
        iconPath.reset()
        // Right vertical stem down to horizontal line pointing left
        iconPath.moveTo(cx + w, cy - h)
        iconPath.lineTo(cx + w, cy + h * 0.6f)
        iconPath.lineTo(cx - w, cy + h * 0.6f)
        canvas.drawPath(iconPath, iconStrokePaint)

        // Left arrowhead
        val ah = 4.2f * dp
        canvas.drawLine(cx - w, cy + h * 0.6f, cx - w + ah, cy + h * 0.6f - ah, iconStrokePaint)
        canvas.drawLine(cx - w, cy + h * 0.6f, cx - w + ah, cy + h * 0.6f + ah, iconStrokePaint)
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

        val ex = oneHandExpandRect.centerX()
        val ey = oneHandExpandRect.centerY()
        val s = 7f * dp
        if (oneHandedMode == KeyboardPrefs.OneHandedMode.LEFT) {
            canvas.drawLine(ex - s, ey, ex + s, ey, iconStrokePaint)
            canvas.drawLine(ex + s * 0.3f, ey - s * 0.6f, ex + s, ey, iconStrokePaint)
            canvas.drawLine(ex + s * 0.3f, ey + s * 0.6f, ex + s, ey, iconStrokePaint)
        } else {
            canvas.drawLine(ex - s, ey, ex + s, ey, iconStrokePaint)
            canvas.drawLine(ex - s * 0.3f, ey - s * 0.6f, ex - s, ey, iconStrokePaint)
            canvas.drawLine(ex - s * 0.3f, ey + s * 0.6f, ex - s, ey, iconStrokePaint)
        }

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
                if (!isTrackpadActive && !alternatesActive) {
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

                if (alternatesActive) {
                    updateAlternatesSelection(x)
                    return true
                }

                val current = activeKey
                if (current != null && current.spec.type == KeyType.CHAR) {
                    val hovered = findKeyAt(x, y)
                    if (hovered != null && hovered !== current && hovered.spec.type == KeyType.CHAR) {
                        handler.removeCallbacks(longPressRunnable)
                        activeKey = hovered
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
        trackpadLastX = x
        trackpadLastY = y
        trackpadAccumX = 0f
        trackpadAccumY = 0f

        if (key == null) return

        listener?.onKeyFeedback(key.spec.isFunctional)

        when (key.spec.type) {
            KeyType.CHAR -> {
                if (key.spec.alternates.size > 1) {
                    handler.postDelayed(longPressRunnable, LONG_PRESS_DELAY_MS)
                }
            }
            KeyType.TASHKEEL -> {
                // Slightly faster long-press for Tashkeel bar (240ms) so holding ◌ً feels instant like iOS!
                if (key.spec.alternates.size > 1) {
                    handler.postDelayed(longPressRunnable, TASHKEEL_HOLD_DELAY_MS)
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
        val selectedAlt = if (alternatesActive && alternatesRawList.isNotEmpty()) {
            alternatesRawList[alternatesSelectedIndex.coerceIn(0, alternatesRawList.lastIndex)]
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
            KeyType.BACKSPACE -> Unit
            KeyType.MODE_SYMBOLS -> listener?.onModeSymbols()
            KeyType.MODE_LETTERS -> listener?.onModeLetters()
            KeyType.MODE_MORE_SYMBOLS -> listener?.onModeMoreSymbols()
            KeyType.EMOJI -> listener?.onEmojiTap()
            KeyType.GLOBE -> listener?.onGlobeTap()
            KeyType.SPACE -> listener?.onSpaceTap()
            KeyType.RETURN -> listener?.onReturnTap()
        }
    }

    fun cancelTimersAndPopups() {
        handler.removeCallbacks(longPressRunnable)
        handler.removeCallbacks(backspaceRepeatRunnable)
        dismissAlternatesOverlay()
    }

    override fun onDetachedFromWindow() {
        cancelTimersAndPopups()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val LONG_PRESS_DELAY_MS = 360L
        private const val TASHKEEL_HOLD_DELAY_MS = 230L
        private const val TRACKPAD_HOLD_MS = 340L
        private const val DOUBLE_TAP_MS = 320L
    }
}
