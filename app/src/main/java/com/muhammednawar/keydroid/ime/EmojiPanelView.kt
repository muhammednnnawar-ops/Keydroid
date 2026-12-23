package com.muhammednawar.keydroid.ime

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.muhammednawar.keydroid.data.KeyboardPrefs

class EmojiPanelView(
    context: Context,
    private val prefs: KeyboardPrefs,
    private val onEmojiClick: (String) -> Unit,
    private val onBackspace: () -> Unit,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private data class EmojiGroup(val icon: String, val emojis: List<String>)

    private val dp = resources.displayMetrics.density
    private var theme: KeyboardTheme = KeyboardTheme.LIGHT
    private var selectedGroupIndex: Int = 0

    private val recyclerView: RecyclerView
    private val emojiAdapter: EmojiAdapter
    private val bottomBar: LinearLayout
    private val categoryViews = ArrayList<TextView>()
    private val btnAbc: TextView
    private val btnDelete: TextView

    private val staticGroups: List<EmojiGroup> = listOf(
        EmojiGroup("🕒", emptyList()), // Dynamic Recent
        EmojiGroup(
            "😀",
            listOf(
                "😀", "😃", "😄", "😁", "😆", "😅", "🤣", "😂",
                "🙂", "🙃", "😉", "😊", "😇", "🥰", "😍", "🤩",
                "😘", "😗", "😚", "😙", "🥲", "😋", "😛", "😜",
                "🤪", "😝", "🤑", "🤗", "🤭", "🤫", "🤔", "🫡",
                "🤐", "🤨", "😐", "😑", "😶", "😏", "😒", "🙄",
                "😬", "😮‍💨", "🤥", "😌", "😔", "😪", "🤤", "😴",
                "😷", "🤒", "🤕", "🤢", "🤮", "🤧", "🥵", "🥶",
                "🥴", "😵", "🤯", "🤠", "🥳", "🥸", "😎", "🤓",
                "🧐", "😕", "😟", "🙁", "😮", "😯", "😲", "😳",
                "🥺", "🥹", "😦", "😧", "😨", "😰", "😥", "😢",
                "😭", "😱", "😖", "😣", "😞", "😓", "😩", "😫",
                "🥱", "😤", "😡", "😠", "🤬", "😈", "💀", "🤡"
            )
        ),
        EmojiGroup(
            "👋",
            listOf(
                "👋", "🤚", "🖐️", "✋", "🖖", "👌", "🤌", "🤏",
                "✌️", "🤞", "🤟", "🤘", "🤙", "👈", "👉", "👆",
                "👇", "☝️", "👍", "👎", "✊", "👊", "🤛", "🤜",
                "👏", "🙌", "🫶", "👐", "🤲", "🤝", "🙏", "💪",
                "👀", "🧠", "🫀", "🗣️", "👤", "👥", "🫂", "🫡"
            )
        ),
        EmojiGroup(
            "❤️",
            listOf(
                "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍",
                "🤎", "💔", "❤️‍🔥", "💕", "💞", "💓", "💗", "💖",
                "💘", "💝", "💟", "✨", "⭐", "🌟", "💫", "🔥",
                "💥", "💯", "✅", "❌", "⭕", "❗", "❓", "⚡"
            )
        ),
        EmojiGroup(
            "🐶",
            listOf(
                "🐶", "🐱", "🐭", "🐹", "🐰", "🦊", "🐻", "🐼",
                "🐨", "🐯", "🦁", "🐮", "🐷", "🐸", "🐵", "🐔",
                "🐧", "🐦", "🦅", "🦉", "🐝", "🦋", "🐢", "🐬",
                "🌸", "🌹", "🌺", "🌻", "🌼", "🌷", "🌱", "🌴",
                "☀️", "🌙", "⛅", "🌧️", "❄️", "🌈", "🌊", "🌍"
            )
        ),
        EmojiGroup(
            "🍔",
            listOf(
                "🍎", "🍊", "🍋", "🍉", "🍇", "🍓", "🍒", "🍑",
                "🥭", "🍍", "🥑", "🍅", "🌽", "🥕", "🥐", "🍞",
                "🧀", "🥚", "🥞", "🍗", "🍔", "🍟", "🍕", "🌭",
                "🥪", "🌮", "🌯", "🥗", "🍝", "🍜", "🍣", "🍩",
                "🍪", "🎂", "🍰", "🍫", "🍿", "☕", "🍵", "🧃"
            )
        ),
        EmojiGroup(
            "⚽",
            listOf(
                "⚽", "🏀", "🏈", "⚾", "🎾", "🏐", "🎱", "🏓",
                "🥊", "🏋️", "🚴", "🏆", "🥇", "🥈", "🥉", "🎯",
                "🎮", "🕹️", "🎲", "🎧", "🎵", "🎶", "🎸", "🎹",
                "🎬", "📷", "📸", "🎨", "🎉", "🎊", "🎈", "🎁"
            )
        ),
        EmojiGroup(
            "✈️",
            listOf(
                "🚗", "🚕", "🚌", "🚑", "🚓", "🚲", "🛵", "🚀",
                "✈️", "🚢", "🏠", "🏢", "🕌", "🕋", "🏥", "🏫",
                "📱", "💻", "⌨️", "🖥️", "⌚", "🔋", "💡", "🔦",
                "🔑", "🔒", "🔓", "📎", "📌", "📝", "📅", "⏰",
                "🇪🇬", "🇸🇦", "🇦🇪", "🇵🇸", "🇯🇴", "🇰🇼", "🇶🇦", "🇺🇸"
            )
        )
    )

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)

        emojiAdapter = EmojiAdapter { emoji ->
            prefs.recordRecentEmoji(emoji)
            onEmojiClick(emoji)
        }

        recyclerView = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 8)
            adapter = emojiAdapter
            itemAnimator = null
            setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
            clipToPadding = false
        }
        addView(recyclerView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        // Authentic iOS bottom emoji category bar: [ABC] [cat icons...] [⌫]
        bottomBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
        }

        btnAbc = TextView(context).apply {
            text = "ABC"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            setOnClickListener { onClose() }
        }
        bottomBar.addView(btnAbc)

        for (i in staticGroups.indices) {
            val tv = TextView(context).apply {
                text = staticGroups[i].icon
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
                layoutParams = LayoutParams(0, (34 * dp).toInt(), 1f)
                setOnClickListener { selectGroup(i) }
            }
            categoryViews.add(tv)
            bottomBar.addView(tv)
        }

        btnDelete = TextView(context).apply {
            text = "⌫"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
            setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
            setOnClickListener { onBackspace() }
        }
        bottomBar.addView(btnDelete)

        addView(bottomBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        selectGroup(1) // Start on Smileys (or Recent if user prefers)
    }

    fun applyTheme(newTheme: KeyboardTheme) {
        theme = newTheme
        setBackgroundColor(theme.keyboardBg)
        btnAbc.setTextColor(theme.keyText)
        btnDelete.setTextColor(theme.keyText)
        updateCategoryHighlights()
    }

    fun refresh() {
        if (selectedGroupIndex == 0) {
            emojiAdapter.submit(prefs.getRecentEmojis())
        }
    }

    private fun selectGroup(index: Int) {
        selectedGroupIndex = index
        val list = if (index == 0) prefs.getRecentEmojis() else staticGroups[index].emojis
        emojiAdapter.submit(list)
        recyclerView.scrollToPosition(0)
        updateCategoryHighlights()
    }

    private fun updateCategoryHighlights() {
        for (i in categoryViews.indices) {
            val tv = categoryViews[i]
            if (i == selectedGroupIndex) {
                tv.background = GradientDrawable().apply {
                    setColor(theme.suggestionHighlightBg)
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
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 25f)
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (42 * dp).toInt()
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
