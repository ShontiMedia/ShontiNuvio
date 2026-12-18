package com.nuvio.app.shonti

import android.content.res.Configuration
import android.content.res.Resources
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import java.util.Locale

/**
 * ShontiNuvio (test phone 2026-12-18, shonti.46): the app switched from Hebrew to English (text and direction) after
 * leaving the player and after opening a nuvio:// link. The activity handles orientation changes itself, and on such
 * an in-place configuration change Android hands over the DEVICE locale and resets Locale.getDefault(), so the
 * app language picked in AppCompat (Hebrew, or English on a Hebrew phone) was lost until a restart.
 * This puts the app language back: on the activity's configuration/resources and default locale, and for Compose.
 */
object ShontiLocaleGuard {
    /** The app language picked in the app (AppCompat), or null for "device language". */
    fun appLocale(): Locale? = AppCompatDelegate.getApplicationLocales().get(0)

    /** [config] with the app language, or null when it already has it (or the app follows the device). */
    fun corrected(config: Configuration): Configuration? {
        val target = appLocale() ?: return null
        val current = config.locales.get(0)
        if (current != null && current.language == target.language) return null
        return Configuration(config).apply {
            setLocale(target)
            setLayoutDirection(target)
        }
    }

    /**
     * Compose resources pick strings by Locale.getDefault() (Locale.current) on every recomposition, so a default
     * locale reset by Android (app-level configuration change) turns strings English even when the layout is right.
     */
    fun fixDefaultLocale() {
        val target = appLocale() ?: return
        if (Locale.getDefault().language != target.language) Locale.setDefault(target)
    }

    /** Re-applies the app language to the default locale and [resources] when a configuration change dropped it. */
    fun fix(resources: Resources, config: Configuration): Configuration {
        val target = appLocale() ?: return config
        fixDefaultLocale()
        val fixed = corrected(config) ?: return config
        @Suppress("DEPRECATION")
        resources.updateConfiguration(fixed, resources.displayMetrics)
        return fixed
    }
}

/** Keeps Compose (strings, resources, layout direction) in the app language even after a configuration change. */
@Composable
fun ShontiLocaleGuard(content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val fixed = remember(configuration) { ShontiLocaleGuard.corrected(configuration) }
    // Always, also when the configuration is already right: the default locale can be reset on its own.
    ShontiLocaleGuard.fixDefaultLocale()
    if (fixed == null) {
        content()
        return
    }
    val direction = if (fixed.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(
        LocalConfiguration provides fixed,
        LocalLayoutDirection provides direction,
    ) {
        content()
    }
}
