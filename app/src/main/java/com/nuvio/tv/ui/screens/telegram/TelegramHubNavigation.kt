package com.nuvio.tv.ui.screens.telegram

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavHostController
import com.nuvio.tv.DrawerItem
import com.nuvio.tv.R
import com.nuvio.tv.features.telegram.TelegramAuthState
import com.nuvio.tv.features.telegram.TelegramConfig
import com.nuvio.tv.features.telegram.TelegramRepository
import com.nuvio.tv.ui.navigation.Screen

/**
 * ShontiNuvio: the ✈️ Telegram menu entry, shown once Telegram is connected on the Shonti page. Disconnecting
 * while on the Telegram screen goes back to Home.
 */
@Composable
fun rememberTelegramMenuItem(currentRoute: String?, navController: NavHostController): DrawerItem? {
    val authState by TelegramRepository.authState.collectAsState()
    // ShontiNuvio: hidden in kids profiles.
    val kids = com.nuvio.tv.shonti.rememberActiveIsKids()
    val shown = com.nuvio.tv.shonti.rememberMenuTabShown(com.nuvio.tv.shonti.ShontiMenuTabs.TELEGRAM) // per profile
    val enabled = !kids && shown && TelegramConfig.isConfigured &&
        (authState is TelegramAuthState.Ready || runCatching { TelegramRepository.hasSession() }.getOrDefault(false))
    LaunchedEffect(enabled, currentRoute) {
        if (!enabled && currentRoute == TELEGRAM_HUB_ROUTE) {
            navController.navigate(Screen.Home.route) {
                popUpTo(navController.graph.startDestinationId) { saveState = false }
                launchSingleTop = true
            }
        }
    }
    val label = stringResource(R.string.tghub_title)
    return remember(enabled, label) {
        if (enabled) DrawerItem(route = TELEGRAM_HUB_ROUTE, label = label, icon = Icons.AutoMirrored.Filled.Send) else null
    }
}
