package com.muhammednawar.keydroid.ime

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import com.muhammednawar.keydroid.data.KeyboardPrefs

data class KeyboardTheme(
    val isDark: Boolean,
    val outerBg: Int,
    val keyboardBg: Int,
    val sheetStroke: Int,
    val toolbarBg: Int,
    val keyBg: Int,
    val keyPressedBg: Int,
    val funcKeyBg: Int,
    val funcKeyPressedBg: Int,
    val shiftActiveBg: Int,
    val shiftActiveTint: Int,
    val actionKeyBg: Int,
    val actionKeyPressedBg: Int,
    val actionKeyText: Int,
    val keyShadow: Int,
    val keyText: Int,
    val keySecondaryText: Int,
    val spaceBadgeText: Int,
    val popupBg: Int,
    val popupStroke: Int,
    val popupHighlightBg: Int,
    val popupHighlightText: Int,
    val divider: Int,
    val suggestionText: Int,
    val suggestionHighlightBg: Int,
    val drawerSurface: Int,
    val drawerCardBg: Int,
    val accentBlue: Int
) {
    companion object {
        val LIGHT = KeyboardTheme(
            isDark = false,
            outerBg = Color.parseColor("#C7C9D1"),
            keyboardBg = Color.parseColor("#D5D7DD"),
            sheetStroke = Color.parseColor("#BFC2CA"),
            toolbarBg = Color.parseColor("#D5D7DD"),
            keyBg = Color.parseColor("#FFFFFF"),
            keyPressedBg = Color.parseColor("#C8CCD4"),
            funcKeyBg = Color.parseColor("#B5B9C2"),
            funcKeyPressedBg = Color.parseColor("#FFFFFF"),
            shiftActiveBg = Color.parseColor("#FFFFFF"),
            shiftActiveTint = Color.parseColor("#000000"),
            actionKeyBg = Color.parseColor("#007AFF"),
            actionKeyPressedBg = Color.parseColor("#0056CC"),
            actionKeyText = Color.parseColor("#FFFFFF"),
            keyShadow = Color.parseColor("#9DA0A8"),
            keyText = Color.parseColor("#000000"),
            keySecondaryText = Color.parseColor("#5C5C60"),
            spaceBadgeText = Color.parseColor("#6E6E73"),
            popupBg = Color.parseColor("#F5F5F7"),
            popupStroke = Color.parseColor("#C7C7CC"),
            popupHighlightBg = Color.parseColor("#007AFF"),
            popupHighlightText = Color.parseColor("#FFFFFF"),
            divider = Color.parseColor("#B8BAC2"),
            suggestionText = Color.parseColor("#1C1C1E"),
            suggestionHighlightBg = Color.parseColor("#E5E7EC"),
            drawerSurface = Color.parseColor("#F2F2F7"),
            drawerCardBg = Color.parseColor("#FFFFFF"),
            accentBlue = Color.parseColor("#007AFF")
        )

        // Exact iOS 26 Dark Liquid Glass palette matched from reference screenshots
        val DARK = KeyboardTheme(
            isDark = true,
            outerBg = Color.parseColor("#0B0B0D"),
            keyboardBg = Color.parseColor("#1A1A1C"),
            sheetStroke = Color.parseColor("#323236"),
            toolbarBg = Color.parseColor("#1A1A1C"),
            keyBg = Color.parseColor("#3A3A3D"),
            keyPressedBg = Color.parseColor("#545458"),
            funcKeyBg = Color.parseColor("#38383B"),
            funcKeyPressedBg = Color.parseColor("#525256"),
            shiftActiveBg = Color.parseColor("#3A3A3D"),
            shiftActiveTint = Color.parseColor("#FFFFFF"),
            actionKeyBg = Color.parseColor("#0A84FF"),
            actionKeyPressedBg = Color.parseColor("#0062CC"),
            actionKeyText = Color.parseColor("#FFFFFF"),
            keyShadow = Color.parseColor("#101012"),
            keyText = Color.parseColor("#FFFFFF"),
            keySecondaryText = Color.parseColor("#98989E"),
            spaceBadgeText = Color.parseColor("#8E8E93"),
            popupBg = Color.parseColor("#444448"),
            popupStroke = Color.parseColor("#5E5E63"),
            popupHighlightBg = Color.parseColor("#68686E"),
            popupHighlightText = Color.parseColor("#FFFFFF"),
            divider = Color.parseColor("#38383A"),
            suggestionText = Color.parseColor("#E5E5EA"),
            suggestionHighlightBg = Color.parseColor("#323236"),
            drawerSurface = Color.parseColor("#141416"),
            drawerCardBg = Color.parseColor("#262629"),
            accentBlue = Color.parseColor("#0A84FF")
        )

        fun resolve(context: Context, mode: KeyboardPrefs.ThemeMode): KeyboardTheme {
            return when (mode) {
                KeyboardPrefs.ThemeMode.LIGHT -> LIGHT
                KeyboardPrefs.ThemeMode.DARK -> DARK
                KeyboardPrefs.ThemeMode.AUTO -> {
                    val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                    if (nightMask == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
                }
            }
        }
    }
}
