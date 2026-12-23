package com.muhammednawar.keydroid.ime

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.muhammednawar.keydroid.data.ClipCategory
import com.muhammednawar.keydroid.data.ClipDatabase
import com.muhammednawar.keydroid.data.ClipItem
import java.util.concurrent.Executors

/**
 * Full Cliproid clipboard history drawer embedded right inside the iOS keyboard.
 * Supports category filtering with counts, pinning, deleting, 1-tap direct paste,
 * and jumping to the companion app for Export (TXT/CSV/JSON) and full search.
 */
class ClipboardPanelView(
    context: Context,
    private val db: ClipDatabase,
    private val onPaste: (String) -> Unit,
    private val onOpenApp: () -> Unit,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private val dp = resources.displayMetrics.density
    private val io = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var theme: KeyboardTheme = KeyboardTheme.LIGHT
    private var selectedCategory: ClipCategory = ClipCategory.ALL

    private val headerBar: LinearLayout
    private val titleView: TextView
    private val btnOpenApp: TextView
    private val btnClose: TextView
    private val chipContainer: LinearLayout
    private val recyclerView: RecyclerView
    private val emptyView: TextView
    private val adapter: DrawerClipAdapter

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)

        // Header row
        headerBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
        }

        titleView = TextView(context).apply {
            text = "الحافظة"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }

        btnOpenApp = TextView(context).apply {
            text = "تصدير / بحث"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
            setOnClickListener { onOpenApp() }
        }

        btnClose = TextView(context).apply {
            text = "إغلاق"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding((10 * dp).toInt(), (5 * dp).toInt(), (6 * dp).toInt(), (5 * dp).toInt())
            setOnClickListener { onClose() }
        }

        headerBar.addView(titleView)
        headerBar.addView(btnOpenApp)
        headerBar.addView(btnClose)
        addView(headerBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Horizontal category chips
        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding((8 * dp).toInt(), (2 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
            clipToPadding = false
        }
        chipContainer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipScroll.addView(chipContainer)
        addView(chipScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Clip list
        adapter = DrawerClipAdapter(
            onPaste = { onPaste(it.content) },
            onTogglePin = { item ->
                io.execute {
                    db.togglePin(item.id)
                    reload()
                }
            },
            onDelete = { item ->
                io.execute {
                    db.delete(item.id)
                    reload()
                }
            }
        )

        recyclerView = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@ClipboardPanelView.adapter
            itemAnimator = null
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), (6 * dp).toInt())
            clipToPadding = false
        }
        addView(recyclerView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        emptyView = TextView(context).apply {
            text = "مفيش نسخ محفوظة حالياً.\nانسخ أي نص أو رابط وهيتحفظ هنا تلقائياً."
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
            visibility = View.GONE
            setPadding((24 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt(), (20 * dp).toInt())
        }
        addView(emptyView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun applyTheme(newTheme: KeyboardTheme) {
        theme = newTheme
        setBackgroundColor(theme.drawerSurface)
        titleView.setTextColor(theme.keyText)
        btnOpenApp.setTextColor(theme.accentBlue)
        btnClose.setTextColor(theme.accentBlue)
        emptyView.setTextColor(theme.keySecondaryText)
        adapter.updateTheme(theme)
        reload()
    }

    fun reload() {
        val cat = selectedCategory
        io.execute {
            val counts = db.getCategoryCounts()
            val effectiveCat = if (cat != ClipCategory.ALL && (counts[cat] ?: 0) == 0) {
                ClipCategory.ALL
            } else {
                cat
            }
            val items = db.query(effectiveCat, "", 80, 0)
            mainHandler.post {
                selectedCategory = effectiveCat
                val total = counts[ClipCategory.ALL] ?: 0
                titleView.text = "الحافظة ($total)"
                renderCategoryChips(counts)
                adapter.submit(items)
                if (items.isEmpty()) {
                    recyclerView.visibility = View.GONE
                    emptyView.visibility = View.VISIBLE
                } else {
                    recyclerView.visibility = View.VISIBLE
                    emptyView.visibility = View.GONE
                }
            }
        }
    }

    private fun renderCategoryChips(counts: Map<ClipCategory, Int>) {
        chipContainer.removeAllViews()
        val categories = ClipCategory.entries.filter { c ->
            c == ClipCategory.ALL || (counts[c] ?: 0) > 0
        }
        for (cat in categories) {
            val count = counts[cat] ?: 0
            val selected = (cat == selectedCategory)
            val chip = TextView(context).apply {
                text = "${cat.label} ($count)"
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
                typeface = Typeface.create("sans-serif-medium", if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (selected) theme.actionKeyText else theme.keyText)
                setPadding((11 * dp).toInt(), (5 * dp).toInt(), (11 * dp).toInt(), (5 * dp).toInt())
                background = GradientDrawable().apply {
                    setColor(if (selected) theme.accentBlue else theme.drawerCardBg)
                    cornerRadius = 14f * dp
                }
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (6 * dp).toInt()
                }
                setOnClickListener {
                    if (selectedCategory != cat) {
                        selectedCategory = cat
                        reload()
                    }
                }
            }
            chipContainer.addView(chip)
        }
    }

    private inner class DrawerClipAdapter(
        private val onPaste: (ClipItem) -> Unit,
        private val onTogglePin: (ClipItem) -> Unit,
        private val onDelete: (ClipItem) -> Unit
    ) : RecyclerView.Adapter<DrawerClipAdapter.VH>() {

        private var items: List<ClipItem> = emptyList()
        private var currentTheme: KeyboardTheme = KeyboardTheme.LIGHT

        fun submit(newItems: List<ClipItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        fun updateTheme(t: KeyboardTheme) {
            currentTheme = t
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val card = LinearLayout(parent.context).apply {
                orientation = VERTICAL
                setPadding((11 * dp).toInt(), (8 * dp).toInt(), (11 * dp).toInt(), (8 * dp).toInt())
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (6 * dp).toInt()
                }
            }

            val topRow = LinearLayout(parent.context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val badge = TextView(parent.context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding((7 * dp).toInt(), (2 * dp).toInt(), (7 * dp).toInt(), (2 * dp).toInt())
            }

            val spacer = View(parent.context).apply {
                layoutParams = LayoutParams(0, 1, 1f)
            }

            val btnPin = TextView(parent.context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                setPadding((8 * dp).toInt(), (2 * dp).toInt(), (8 * dp).toInt(), (2 * dp).toInt())
            }

            val btnDel = TextView(parent.context).apply {
                text = "✕"
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                setPadding((8 * dp).toInt(), (2 * dp).toInt(), (4 * dp).toInt(), (2 * dp).toInt())
            }

            topRow.addView(badge)
            topRow.addView(spacer)
            topRow.addView(btnPin)
            topRow.addView(btnDel)

            val contentView = TextView(parent.context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, (4 * dp).toInt(), 0, 0)
            }

            card.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            card.addView(contentView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            return VH(card, badge, btnPin, btnDel, contentView)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.card.background = GradientDrawable().apply {
                setColor(currentTheme.drawerCardBg)
                cornerRadius = 10f * dp
            }

            holder.badge.text = item.category.label
            holder.badge.setTextColor(item.category.badgeTextColor(currentTheme.isDark))
            holder.badge.background = GradientDrawable().apply {
                setColor(item.category.badgeBgColor(currentTheme.isDark))
                cornerRadius = 6f * dp
            }

            holder.btnPin.text = if (item.pinned) "📌" else "☆"
            holder.btnPin.setTextColor(if (item.pinned) currentTheme.accentBlue else currentTheme.keySecondaryText)
            holder.btnDel.setTextColor(currentTheme.keySecondaryText)

            holder.content.text = item.content
            holder.content.setTextColor(currentTheme.keyText)

            holder.card.setOnClickListener { onPaste(item) }
            holder.btnPin.setOnClickListener { onTogglePin(item) }
            holder.btnDel.setOnClickListener { onDelete(item) }
        }

        inner class VH(
            val card: LinearLayout,
            val badge: TextView,
            val btnPin: TextView,
            val btnDel: TextView,
            val content: TextView
        ) : RecyclerView.ViewHolder(card)
    }
}
