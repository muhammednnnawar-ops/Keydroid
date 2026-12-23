package com.muhammednawar.keydroid.ime

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import com.muhammednawar.keydroid.data.KeyboardPrefs

data class KeyboardTheme(
    val isDark: Boolean,
    val keyboardBg: Int,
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
            keyboardBg = Color.parseColor("#D1D3D9"),
            toolbarBg = Color.parseColor("#D1D3D9"),
            keyBg = Color.parseColor("#FFFFFF"),
            keyPressedBg = Color.parseColor("#BCC0C8"),
            funcKeyBg = Color.parseColor("#ABB0BA"),
            funcKeyPressedBg = Color.parseColor("#FFFFFF"),
            shiftActiveBg = Color.parseColor("#FFFFFF"),
            shiftActiveTint = Color.parseColor("#000000"),
            actionKeyBg = Color.parseColor("#007AFF"),
            actionKeyPressedBg = Color.parseColor("#0056CC"),
            actionKeyText = Color.parseColor("#FFFFFF"),
            keyShadow = Color.parseColor("#898A8D"),
            keyText = Color.parseColor("#000000"),
            keySecondaryText = Color.parseColor("#48484A"),
            popupBg = Color.parseColor("#FFFFFF"),
            popupStroke = Color.parseColor("#C6C6C8"),
            popupHighlightBg = Color.parseColor("#007AFF"),
            popupHighlightText = Color.parseColor("#FFFFFF"),
            divider = Color.parseColor("#B6B8BE"),
            suggestionText = Color.parseColor("#1C1C1E"),
            suggestionHighlightBg = Color.parseColor("#E5E7EC"),
            drawerSurface = Color.parseColor("#F2F2F7"),
            drawerCardBg = Color.parseColor("#FFFFFF"),
            accentBlue = Color.parseColor("#007AFF")
        )

        val DARK = KeyboardTheme(
            isDark = true,
            keyboardBg = Color.parseColor("#1C1C1E"),
            toolbarBg = Color.parseColor("#1C1C1E"),
            keyBg = Color.parseColor("#535356"),
            keyPressedBg = Color.parseColor("#76767A"),
            funcKeyBg = Color.parseColor("#38383B"),
            funcKeyPressedBg = Color.parseColor("#535356"),
            shiftActiveBg = Color.parseColor("#FFFFFF"),
            shiftActiveTint = Color.parseColor("#000000"),
            actionKeyBg = Color.parseColor("#0A84FF"),
            actionKeyPressedBg = Color.parseColor("#0062CC"),
            actionKeyText = Color.parseColor("#FFFFFF"),
            keyShadow = Color.parseColor("#0E0E10"),
            keyText = Color.parseColor("#FFFFFF"),
            keySecondaryText = Color.parseColor("#AEAEB2"),
            popupBg = Color.parseColor("#636366"),
            popupStroke = Color.parseColor("#48484A"),
            popupHighlightBg = Color.parseColor("#0A84FF"),
            popupHighlightText = Color.parseColor("#FFFFFF"),
            divider = Color.parseColor("#38383A"),
            suggestionText = Color.parseColor("#F2F2F7"),
            suggestionHighlightBg = Color.parseColor("#3A3A3C"),
            drawerSurface = Color.parseColor("#1C1C1E"),
            drawerCardBg = Color.parseColor("#2C2C2E"),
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
