package com.nuvio.tv.shonti

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.network.ShontiDns
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.ProfileSettingsSyncService
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ShontiNuvio: "reset to Shonti recommended settings". Puts the look, Home layout options, player,
 * subtitles, trailers and source-badge settings of the current profile back to the defaults we
 * ship (code defaults + the one-time Shonti seeds), then saves that to the account so a sync
 * doesn't bring the old values back.
 *
 * Never touched: add-ons, the Shonti build, Home rows (order, hidden rows, names), accounts and
 * keys (Nuvio, Trakt, debrid, MDBList, Telegram), watch history, library, profiles, kids and
 * content filters, and the app language.
 */
@Singleton
class ShontiSettingsReset @Inject constructor(
    @ApplicationContext private val context: Context,
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager,
    private val playerSettings: PlayerSettingsDataStore,
    private val profileSettingsSync: ProfileSettingsSyncService,
) {

    suspend fun reset(): Boolean = withContext(Dispatchers.IO) {
        val profileId = profileManager.activeProfileId.value
        runCatching {
            RESET_FEATURES.forEach { (feature, keep) ->
                factory.get(profileId, feature).edit { prefs ->
                    prefs.asMap().keys
                        // One-time upgrade markers stay, so old upgrades don't run again.
                        .filter { it.name !in keep && !it.name.startsWith("migration_") }
                        .forEach { key ->
                            @Suppress("UNCHECKED_CAST")
                            prefs.remove(key as Preferences.Key<Any>)
                        }
                }
            }
            // TMDB's code default is English; Shonti rows and titles are Hebrew (English on the English install).
            factory.get(profileId, "tmdb_settings").edit { prefs ->
                prefs[stringPreferencesKey("tmdb_language")] = if (ShontiEdition.isEnglish(context)) "en" else "he"
            }
            // The seeded flags were cleared above, so Hebrew subtitles, auto skip, next episode etc. come back.
            playerSettings.reapplyShontiDefaults(profileId)

            // App-wide Shonti switches, back to their shipped values.
            ShontiHebrewBadge.setHebrewFirst(context, !ShontiEdition.isEnglish(context))
            ShontiMaxQuality.setEnabled(context, false)
            ShontiResumeRewind.setEnabled(context, true)
            ShontiCatalogTranslator.setEnabled(context, true)
            ShontiDns.setEncrypted(true)
            ShontiCastPortrait.setEnabled(context, true)
            ShontiFolderCarousel.setEnabled(context, false)
            com.nuvio.tv.shonti.music.MusicRadio.setAuto(true)
            // The weather's city stays: it's the user's own, not a recommendation.
            com.nuvio.tv.ui.screens.home.ShontiHomeCard.setEnabled(context, true)
            com.nuvio.tv.reshaped.livetv.LiveNowStore.setEnabled(context, true)
            com.nuvio.tv.ui.screens.home.ShontiCinemaMode.set(context, com.nuvio.tv.ui.screens.home.ShontiCinemaMode.DEFAULT_SECONDS)
            com.nuvio.tv.ui.screens.player.autosync.AutoSyncPreferences.setEnabled(context, true)
            com.nuvio.tv.ui.screens.player.ShontiLiveDub.setVoice(context, com.nuvio.tv.ui.screens.player.ShontiLiveDub.Voices.Default)
            com.nuvio.tv.ui.screens.player.ShontiLiveDub.setSyncPicture(context, false)
            com.nuvio.tv.ui.screens.player.ShontiLiveDub.setSyncTrim(context, com.nuvio.tv.ui.screens.player.ShontiLiveDub.SYNC_TRIM_DEFAULT)
        }.onFailure { Log.e(TAG, "reset failed", it) }.isSuccess.also { ok ->
            // Account settings win at the next sync, so save the reset there now.
            if (ok) profileSettingsSync.pushCurrentProfileToRemote()
        }
    }

    private companion object {
        const val TAG = "ShontiSettingsReset"

        /** Feature store -> keys kept. Everything else in the store goes back to its default. */
        val RESET_FEATURES: Map<String, Set<String>> = mapOf(
            "theme_settings" to emptySet(),
            "layout_settings" to setOf(
                "has_chosen_layout",
                "hero_catalog_key",
                "hero_catalog_keys",
                "home_catalog_order_keys",
                "disabled_home_catalog_keys",
                "custom_catalog_titles",
            ),
            "player_settings" to setOf("last_playback_diagnostics_json"),
            "stream_badge_settings" to emptySet(),
            "trailer_settings" to emptySet(),
            "tmdb_settings" to emptySet(),
            "ambient_mode_settings" to setOf("ambient_catalog_keys"),
        )
    }
}
