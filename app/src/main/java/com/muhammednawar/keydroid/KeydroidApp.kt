package com.muhammednawar.keydroid

import android.app.Application
import com.muhammednawar.keydroid.data.ClipDatabase
import com.muhammednawar.keydroid.data.ClipboardCaptureManager
import com.muhammednawar.keydroid.data.KeyboardPrefs

class KeydroidApp : Application() {

    lateinit var prefs: KeyboardPrefs
        private set

    lateinit var database: ClipDatabase
        private set

    lateinit var clipboardCapture: ClipboardCaptureManager
        private set

    override fun onCreate() {
        super.onCreate()
        prefs = KeyboardPrefs(this)
        database = ClipDatabase.getInstance(this)
        clipboardCapture = ClipboardCaptureManager(this, database, prefs)
    }
}
