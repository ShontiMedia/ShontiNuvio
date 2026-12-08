package com.nuvio.tv.shonti

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dagger.hilt.android.EntryPointAccessors

/**
 * ShontiNuvio: true while the active profile is a kids profile. Kids profiles hide Live TV and the Telegram screen
 * (open channels and group content can't be filtered by age), like the kids mode in other Israeli builds.
 */
@Composable
fun rememberActiveIsKids(): Boolean {
    val context = LocalContext.current
    val service = remember(context) {
        runCatching {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java)
                .shontiBuildService()
        }.getOrNull()
    } ?: return false
    val profileId by service.activeProfileIdFlow.collectAsState()
    return remember(profileId) { service.isKidsProfile(profileId) }
}

/** The same answer for code outside Compose, kept current by [ShontiBuildService]. */
object ShontiKidsState {
    @Volatile
    var active: Boolean = false
}
