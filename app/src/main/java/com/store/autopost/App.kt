package com.store.autopost

import android.app.Application
import android.webkit.WebView

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Separate WebView profile directory: WhatsApp's cookies/IndexedDB live apart from anything else in the process.
        // Must run before the first WebView is created.
        WebView.setDataDirectorySuffix("wa")
    }
}
