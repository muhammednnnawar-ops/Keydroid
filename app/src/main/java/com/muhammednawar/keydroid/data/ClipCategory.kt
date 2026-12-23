package com.muhammednawar.keydroid.data

import android.graphics.Color

enum class ClipCategory(
    val id: String,
    val label: String,
    val lightBgHex: String,
    val lightTextHex: String,
    val darkBgHex: String,
    val darkTextHex: String
) {
    ALL("ALL", "الكل", "#E5E5EA", "#1C1C1E", "#2C2C2E", "#F2F2F7"),
    YOUTUBE_SHORTS("YOUTUBE_SHORTS", "YouTube Shorts", "#FFE5E5", "#D70015", "#3B1518", "#FF6B6B"),
    YOUTUBE_VIDEO("YOUTUBE_VIDEO", "YouTube", "#FFE8E6", "#C92A2A", "#36181A", "#F87171"),
    INSTAGRAM_REEL("INSTAGRAM_REEL", "IG Reels", "#FCE7F3", "#BE185D", "#33172D", "#F472B6"),
    INSTAGRAM_PROFILE("INSTAGRAM_PROFILE", "IG Profiles", "#F3E8FF", "#7E22CE", "#2B1836", "#C084FC"),
    INSTAGRAM_POST("INSTAGRAM_POST", "IG Posts", "#FAE8FF", "#A21CAF", "#321A2B", "#E879F9"),
    TIKTOK("TIKTOK", "TikTok", "#CCFBF1", "#0F766E", "#122B30", "#2DD4BF"),
    FACEBOOK("FACEBOOK", "Facebook", "#DBEAFE", "#1D4ED8", "#152540", "#60A5FA"),
    TWITTER_X("TWITTER_X", "X / Twitter", "#E5E7EB", "#1F2937", "#24272F", "#E2E8F0"),
    TELEGRAM("TELEGRAM", "Telegram", "#E0F2FE", "#0369A1", "#122A3A", "#38BDF8"),
    WHATSAPP("WHATSAPP", "WhatsApp", "#DCFCE7", "#15803D", "#132E20", "#4ADE80"),
    LINK("LINK", "روابط", "#E0E7FF", "#4338CA", "#1C2442", "#818CF8"),
    PHONE("PHONE", "أرقام", "#D1FAE5", "#047857", "#122B24", "#34D399"),
    EMAIL("EMAIL", "إيميلات", "#FEF3C7", "#B45309", "#332613", "#FBBF24"),
    TEXT("TEXT", "نصوص", "#E5E5EA", "#636366", "#2C2C2E", "#AEAEB2");

    fun badgeBgColor(isDark: Boolean): Int = Color.parseColor(if (isDark) darkBgHex else lightBgHex)
    fun badgeTextColor(isDark: Boolean): Int = Color.parseColor(if (isDark) darkTextHex else lightTextHex)

    companion object {
        fun fromId(id: String?): ClipCategory =
            entries.firstOrNull { it.id == id } ?: TEXT
    }
}
