package com.nuvio.app.shonti

import android.content.Context

internal actual object ShontiEdition {
    private var appContext: Context? = null
    @Volatile private var english: Boolean? = null

    /** Called first thing in MainActivity, before the app language is applied. */
    fun initialize(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    actual val isEnglish: Boolean
        get() {
            english?.let { return it }
            val context = appContext ?: return false
            synchronized(this) {
                english?.let { return it }
                val prefs = context.getSharedPreferences("shonti_edition", Context.MODE_PRIVATE)
                val edition = prefs.getString("edition", null) ?: run {
                    val fromApk = runCatching {
                        context.assets.open("shonti_edition.txt").bufferedReader().use { it.readText().trim().lowercase() }
                    }.getOrNull()
                    val value = if (fromApk == "en") "en" else "he"
                    prefs.edit().putString("edition", value).apply()
                    value
                }
                return (edition == "en").also { english = it }
            }
        }
}
