package com.muhammednawar.keydroid.ime

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.muhammednawar.keydroid.R
import com.muhammednawar.keydroid.data.KeyboardPrefs

class EmojiPanelView(
    context: Context,
    private val prefs: KeyboardPrefs,
    private val onEmojiClick: (String) -> Unit,
    private val onBackspace: () -> Unit,
    private val onOpenClipboard: () -> Unit,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private data class EmojiGroup(val icon: String, val label: String, val emojis: List<String>)

    private val dp = resources.displayMetrics.density
    private var theme: KeyboardTheme = KeyboardTheme.DARK
    private var selectedGroupIndex: Int = 1

    private val headerRow: LinearLayout
    private val searchPill: TextView
    private val clipboardPill: TextView
    private val recyclerView: RecyclerView
    private val emojiAdapter: EmojiAdapter
    private val bottomBar: LinearLayout
    private val categoryViews = ArrayList<TextView>()
    private val btnAbc: TextView
    private val btnDelete: ImageView

    private val staticGroups: List<EmojiGroup> = listOf(
        EmojiGroup("🕒", "الأخيرة", emptyList()),
        EmojiGroup(
            "☺",
            "الوجوه",
            listOf(
                "😅", "👀", "😍", "😘", "😔", "👍", "😂",
                "🤍", "👌", "😭", "😏", "✌️", "🙈", "❤️",
                "💵", "☺️", "😩", "😀", "😉", "😎", "😜",
                "😑", "😒", "😊", "💕", "😳", "😌", "🥰",
                "😃", "😄", "😁", "😆", "🤣", "🙂", "😇",
                "🤩", "😋", "😛", "🤪", "🤑", "🤗", "🤭",
                "🤫", "🤔", "🫡", "🤐", "🤨", "😐", "😶",
                "🙄", "😬", "😴", "😷", "🤒", "🥵", "🥶",
                "🤯", "🤠", "🥳", "🤓", "🧐", "😕", "😮",
                "😲", "🥺", "🥹", "😢", "😱", "😤", "😡",
                "🤬", "😈", "💀", "🤡", "🫶", "🙏", "👏"
            )
        ),
        EmojiGroup(
            "🐶",
            "الطبيعة",
            listOf(
                "🐶", "🐱", "🐭", "🐹", "🐰", "🦊", "🐻",
                "🐼", "🐨", "🐯", "🦁", "🐮", "🐷", "🐸",
                "🐵", "🐔", "🐧", "🐦", "🦅", "🦉", "🐝",
                "🦋", "🐢", "🐬", "🌸", "🌹", "🌺", "🌻",
                "🌼", "🌷", "🌱", "🌴", "☀️", "🌙", "⛅",
                "🌧️", "❄️", "🌈", "🌊", "🌍", "🔥", "✨"
            )
        ),
        EmojiGroup(
            "🍎",
            "الطعام",
            listOf(
                "🍎", "🍊", "🍋", "🍉", "🍇", "🍓", "🍒",
                "🍑", "🥭", "🍍", "🥑", "🍅", "🌽", "🥕",
                "🥐", "🍞", "🧀", "🥚", "🥞", "🍗", "🍔",
                "🍟", "🍕", "🌭", "🥪", "🌮", "🌯", "🥗",
                "🍝", "🍜", "🍣", "🍩", "🍪", "🎂", "🍰",
                "🍫", "🍿", "☕", "🍵", "🧃", "🥤", "🧊"
            )
        ),
        EmojiGroup(
            "⚽",
            "النشاطات",
            listOf(
                "⚽", "🏀", "🏈", "⚾", "🎾", "🏐", "🎱",
                "🏓", "🥊", "🏋️", "🚴", "🏆", "🥇", "🥈",
                "🥉", "🎯", "🎮", "🕹️", "🎲", "🎧", "🎵",
                "🎶", "🎸", "🎹", "🎬", "📷", "📸", "🎨",
                "🎉", "🎊", "🎈", "🎁", "🎀", "🎗️", "🏅"
            )
        ),
        EmojiGroup(
            "🚗",
            "السفر",
            listOf(
                "🚗", "🚕", "🚌", "🚑", "🚓", "🚲", "🛵",
                "🚀", "✈️", "🚢", "🏠", "🏢", "🕌", "🕋",
                "🏥", "🏫", "🏝️", "🏔️", "🗽", "🎡", "🎢",
                "⛺", "⛽", "🚦", "⚓", "🧭", "🗺️", "🧳"
            )
        ),
        EmojiGroup(
            "💡",
            "الأدوات",
            listOf(
                "📱", "💻", "⌨️", "🖥️", "⌚", "🔋", "💡",
                "🔦", "🔑", "🔒", "🔓", "📎", "📌", "📝",
                "📅", "⏰", "💰", "💳", "💎", "📦", "📩",
                "✉️", "📚", "📖", "✏️", "🖊️", "🔍", "⚙️"
            )
        ),
        EmojiGroup(
            "♡",
            "الرموز",
            listOf(
                "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤",
                "🤍", "🤎", "💔", "❤️‍🔥", "💕", "💞", "💓",
                "💗", "💖", "💘", "💝", "⭐", "🌟", "💫",
                "💥", "💯", "✅", "❌", "⭕", "❗", "❓",
                "⚡", "♻️", "✔️", "➕", "➖", "✖️", "➗"
            )
        ),
        EmojiGroup(
            "⚑",
            "الأعلام",
            listOf(
                "🇪🇬", "🇸🇦", "🇦🇪", "🇵🇸", "🇯🇴", "🇰🇼", "🇶🇦",
                "🇧🇭", "🇴🇲", "🇱🇧", "🇸🇾", "🇮🇶", "🇲🇦", "🇩🇿",
                "🇹🇳", "🇱🇾", "🇸🇩", "🇾🇪", "🇺🇸", "🇬🇧", "🇫🇷",
                "🇩🇪", "🇮🇹", "🇪🇸", "🇹🇷", "🇯🇵", "🇰🇷", "🇧🇷"
            )
        )
    )

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)

        // Top Header Bar matching Screenshot 3: [Search/Category Pill] + [Clipboard Pill]
        headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
        }

        searchPill = TextView(context).apply {
            text = "🔍  الوجوه والتعبيرات"
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            layoutParams = LayoutParams(0, (36 * dp).toInt(), 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
            setOnClickListener {
                // Quick cycle to next emoji group on tap
                selectGroup((selectedGroupIndex + 1) % staticGroups.size)
            }
        }

        clipboardPill = TextView(context).apply {
            text = "الحافظة"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, (36 * dp).toInt())
            setOnClickListener { onOpenClipboard() }
        }

        headerRow.addView(searchPill)
        headerRow.addView(clipboardPill)
        addView(headerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        emojiAdapter = EmojiAdapter { emoji ->
            prefs.recordRecentEmoji(emoji)
            onEmojiClick(emoji)
        }

        recyclerView = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 7)
            adapter = emojiAdapter
            itemAnimator = null
            setPadding((6 * dp).toInt(), (2 * dp).toInt(), (6 * dp).toInt(), (2 * dp).toInt())
            clipToPadding = false
        }
        addView(recyclerView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // Bottom Emoji Category Strip matching Screenshot 3: [ابج / ABC] [icons...] [⌫]
        bottomBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
        }

        btnAbc = TextView(context).apply {
            text = "ابج"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
            setOnClickListener { onClose() }
        }
        bottomBar.addView(btnAbc)

        for (i in staticGroups.indices) {
            val tv = TextView(context).apply {
                text = staticGroups[i].icon
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16.5f)
                layoutParams = LayoutParams(0, (32 * dp).toInt(), 1f)
                setOnClickListener { selectGroup(i) }
            }
            categoryViews.add(tv)
            bottomBar.addView(tv)
        }

        btnDelete = ImageView(context).apply {
            setImageResource(R.drawable.ic_ios_backspace)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LayoutParams((36 * dp).toInt(), (32 * dp).toInt())
            setOnClickListener { onBackspace() }
        }
        bottomBar.addView(btnDelete)

        addView(bottomBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        selectGroup(1)
    }

    fun applyTheme(newTheme: KeyboardTheme, language: KeyboardPrefs.KeyboardLanguage) {
        theme = newTheme
        setBackgroundColor(theme.keyboardBg)

        btnAbc.text = if (language == KeyboardPrefs.KeyboardLanguage.AR) "ابج" else "ABC"
        btnAbc.setTextColor(theme.keyText)
        btnDelete.setColorFilter(theme.keyText)

        searchPill.background = GradientDrawable().apply {
            setColor(theme.funcKeyBg)
            cornerRadius = 18f * dp
        }
        searchPill.setTextColor(theme.keySecondaryText)

        clipboardPill.background = GradientDrawable().apply {
            setColor(theme.funcKeyBg)
            cornerRadius = 18f * dp
        }
        clipboardPill.setTextColor(theme.keyText)

        updateCategoryHighlights()
    }

    fun refresh() {
        if (selectedGroupIndex == 0) {
            emojiAdapter.submit(prefs.getRecentEmojis())
        }
    }

    private fun selectGroup(index: Int) {
        selectedGroupIndex = index
        val group = staticGroups[index]
        searchPill.text = "🔍  ${group.label}"
        val list = if (index == 0) prefs.getRecentEmojis() else group.emojis
        emojiAdapter.submit(list)
        recyclerView.scrollToPosition(0)
        updateCategoryHighlights()
    }

    private fun updateCategoryHighlights() {
        for (i in categoryViews.indices) {
            val tv = categoryViews[i]
            tv.setTextColor(theme.keyText)
            if (i == selectedGroupIndex) {
                tv.background = GradientDrawable().apply {
                    setColor(theme.keyBg)
                    cornerRadius = 16f * dp
                }
            } else {
                tv.background = null
            }
        }
    }

    private inner class EmojiAdapter(
        private val onClick: (String) -> Unit
    ) : RecyclerView.Adapter<EmojiAdapter.VH>() {

        private var items: List<String> = emptyList()

        fun submit(list: List<String>) {
            items = list
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val tv = TextView(parent.context).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 28f)
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (46 * dp).toInt()
                )
            }
            return VH(tv)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val emoji = items[position]
            holder.tv.text = emoji
            holder.tv.setOnClickListener { onClick(emoji) }
        }

        inner class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)
    }
}
