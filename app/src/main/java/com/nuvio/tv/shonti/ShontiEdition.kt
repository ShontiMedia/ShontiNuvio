package com.nuvio.tv.shonti

import android.content.Context

/**
 * ShontiNuvio English install (owner 2026-12-18): one more download, ShontiNuvio-English.apk, that starts fully in
 * English (app language, Shonti Data titles and catalogs, Live TV names, English subtitles first, no Hebrew-first
 * source order). It is the same build as the Hebrew APK with one extra file, assets/shonti_edition.txt = "en",
 * added and re-signed with the same key in CI (shonti-build.yml), so both update each other normally.
 *
 * The edition is read once, on the first start after a fresh install, and kept: the in-app updater installs the
 * regular APK later and the install stays English. An existing install never changes edition.
 */
object ShontiEdition {
    private const val PREFS = "shonti_edition"
    private const val KEY = "edition"
    private const val ASSET = "shonti_edition.txt"

    @Volatile private var english: Boolean? = null

    fun isEnglish(context: Context): Boolean {
        english?.let { return it }
        synchronized(this) {
            english?.let { return it }
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val edition = prefs.getString(KEY, null) ?: run {
                // Only a fresh install takes the edition from the APK: an existing Hebrew install that gets the
                // English APK as an update stays as it was.
                val freshInstall = !context.applicationContext
                    .getSharedPreferences("app_locale", Context.MODE_PRIVATE).contains("locale_tag")
                val fromApk = if (!freshInstall) null else runCatching {
                    context.applicationContext.assets.open(ASSET).bufferedReader().use { it.readText().trim().lowercase() }
                }.getOrNull()
                val value = if (fromApk == "en") "en" else "he"
                prefs.edit().putString(KEY, value).apply()
                value
            }
            return (edition == "en").also { english = it }
        }
    }
}
