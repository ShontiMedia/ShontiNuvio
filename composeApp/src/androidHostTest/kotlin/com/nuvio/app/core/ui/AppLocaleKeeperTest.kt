package com.nuvio.app.core.ui

import android.app.Application
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.core.os.LocaleListCompat
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = Application::class)
class AppLocaleKeeperTest {
    private val hebrew = Locale.forLanguageTag("he").language

    @After
    fun reset() = AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())

    @Test
    fun localeResetWithoutACallbackIsUndoneBeforeTheNextTextsAreDrawn() {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("he"))
        val state = mutableStateOf(0)
        Snapshot.sendApplyNotifications() // a write to a state made in the same snapshot is not reported
        AppLocaleKeeper.register(RuntimeEnvironment.getApplication())
        LocaleList.setDefault(LocaleList(Locale.ENGLISH))
        assertEquals("en", Locale.getDefault().language)

        state.value = 1
        Snapshot.sendApplyNotifications()

        assertEquals(hebrew, Locale.getDefault().language)
        assertEquals(hebrew, LocaleList.getDefault().get(0).language)
    }
}
