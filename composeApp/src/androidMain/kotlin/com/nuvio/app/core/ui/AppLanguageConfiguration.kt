package com.nuvio.app.core.ui

import android.content.res.Configuration
import android.os.LocaleList
import android.text.TextUtils
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import java.util.Locale

/**
 * ShontiNuvio: keeps the app language (e.g. Hebrew) when the activity handles a configuration change itself.
 *
 * MainActivity declares configChanges (orientation, screenSize, uiMode...), so on Android 12 and older a lock/unlock
 * or rotation hands Compose the SYSTEM configuration, without the per-app locale AppCompat applied at creation.
 * Compose resources read the locale from LocalConfiguration, so the whole app switched to the phone's language
 * (English) until restart (test phone, build shonti.105, 2026-12-19). Here the app locale goes back on top.
 */
@Composable
fun AppLanguageConfiguration(content: @Composable () -> Unit) {
    val base = LocalConfiguration.current
    val appLocales = AppCompatDelegate.getApplicationLocales()
    if (appLocales.isEmpty) {
        content()
        return
    }
    val tags = appLocales.toLanguageTags()
    val configuration = remember(base, tags) {
        val wanted = LocaleList.forLanguageTags(tags)
        // Android also resets the JVM default locale to the system one on these changes; our own texts (heEn via
        // Compose Locale.current) read it, so Shonti settings turned English too. Set it back before children compose.
        if (LocaleList.getDefault().get(0)?.language != wanted.get(0)?.language) {
            LocaleList.setDefault(wanted)
            wanted.get(0)?.let { Locale.setDefault(it) }
        }
        if (base.locales.get(0)?.language == wanted.get(0)?.language) {
            base
        } else {
            Configuration(base).apply {
                setLocales(wanted)
                setLayoutDirection(wanted.get(0))
            }
        }
    }
    val primary: Locale = configuration.locales.get(0) ?: Locale.getDefault()
    val direction =
        if (TextUtils.getLayoutDirectionFromLocale(primary) == View.LAYOUT_DIRECTION_RTL) LayoutDirection.Rtl
        else LayoutDirection.Ltr
    CompositionLocalProvider(
        LocalConfiguration provides configuration,
        LocalLayoutDirection provides direction,
    ) {
        content()
    }
}
