package com.nuvio.app.core.ui

import android.app.Application
import android.content.ComponentCallbacks
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.text.TextUtils
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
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
        if (base.locales.get(0)?.language == wanted.get(0)?.language) {
            base
        } else {
            Configuration(base).apply {
                setLocales(wanted)
                setLayoutDirection(wanted.get(0))
            }
        }
    }
    // Compose texts (stringResource via Locale.current) and our heEn() read the process default locale.
    reapplyAppDefaultLocale()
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

/**
 * Android resets the process default locale to the SYSTEM one whenever a configuration reaches the app (lock/unlock,
 * rotation), even when the activity itself is not told. Compose 1.13 picks texts by Locale.current (= that default),
 * so the app turned English on an English phone (shonti.109, 4th lock). Called from MainActivity on every
 * configuration change and resume, and from an application callback, before the next frame is drawn.
 */
fun reapplyAppDefaultLocale() {
    val appLocales = AppCompatDelegate.getApplicationLocales()
    if (appLocales.isEmpty) return
    val first = appLocales.get(0) ?: return
    if (LocaleList.getDefault().get(0)?.language == first.language && Locale.getDefault().language == first.language) return
    LocaleList.setDefault(LocaleList.forLanguageTags(appLocales.toLanguageTags()))
    Locale.setDefault(first)
}

/** Application-level callback: a configuration can reach the process without the activity being told. */
object AppLocaleKeeper : ComponentCallbacks {
    private var registered = false

    fun register(application: Application) {
        if (registered) return
        registered = true
        application.registerComponentCallbacks(this)
        // Android 12 and older (ConfigurationController.handleConfigurationChanged) reset the default locale and then
        // return without any callback when the configuration is an outdated one, as can happen when the player turns
        // the screen. Player and sources texts drawn after that were English until the app was reopened (shonti.145).
        // State changes are what make Compose draw new texts, so the locale is checked right before that.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Snapshot.registerApplyObserver { _, _ -> reapplyAppDefaultLocale() }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) = reapplyAppDefaultLocale()

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() = Unit
}
