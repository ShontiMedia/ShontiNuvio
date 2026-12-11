@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.shonti.ShontiBuildEntryPoint
import com.nuvio.tv.shonti.ShontiBuildService
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

/**
 * ShontiNuvio: kids profiles. Inside a regular (non-main) profile: "make this a kids profile" (kids Data with a PG cap,
 * kids folders, no plugins). Works signed out and inside a Nuvio account (there only this profile's add-ons change).
 * Inside a kids profile the switch is locked; it is turned off from the main profile, which the parent protects with
 * a PIN on the profile screen.
 */
internal fun LazyListScope.shontiKidsSettingsItems() {
    item(key = "shonti_kids") {
        val context = LocalContext.current
        val service = remember {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java).shontiBuildService()
        }
        val scope = rememberCoroutineScope()
        var signedOut by remember { mutableStateOf(true) }
        var refresh by remember { mutableStateOf(0) }
        var busy by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<ShontiBuildService.KidsResult?>(null) }
        LaunchedEffect(refresh) { signedOut = service.isBuiltInBuildActive() }

        val activeId = remember(refresh) { service.activeProfileIdNow() }
        val isMain = activeId == 1
        val isKids = remember(refresh) { service.isKidsProfile(activeId) }
        val mainHasPin = remember(refresh) { service.hasLocalPin(1) }

        if (isMain) {
            val kids = remember(refresh) { service.kidsProfiles() }
            if (kids.isEmpty()) {
                SettingsToggleRow(
                    title = stringResource(R.string.shonti_kids_title),
                    subtitle = stringResource(R.string.shonti_kids_main_hint),
                    checked = false,
                    enabled = false,
                    onToggle = {},
                )
            } else {
                androidx.compose.foundation.layout.Column {
                    kids.forEach { profile ->
                        SettingsToggleRow(
                            title = stringResource(R.string.shonti_kids_profile_named, profile.name),
                            subtitle = stringResource(
                                if (mainHasPin) R.string.shonti_kids_release_hint else R.string.shonti_kids_set_pin_hint
                            ),
                            checked = true,
                            enabled = true,
                            onToggle = {
                                service.releaseKidsProfile(profile.id)
                                refresh++
                            },
                        )
                        val age = remember(refresh) { service.kidsAge(profile.id) }
                        var picking by remember { mutableStateOf(false) }
                        val ageLabels = mapOf(
                            ShontiBuildService.KidsAge.UpTo7 to stringResource(R.string.shonti_kids_age_7),
                            ShontiBuildService.KidsAge.UpTo12 to stringResource(R.string.shonti_kids_age_12),
                            ShontiBuildService.KidsAge.Teens to stringResource(R.string.shonti_kids_age_13),
                            ShontiBuildService.KidsAge.All to stringResource(R.string.shonti_kids_age_all),
                        )
                        SettingsActionRow(
                            title = stringResource(R.string.shonti_kids_age_title, profile.name),
                            subtitle = stringResource(R.string.shonti_kids_age_hint),
                            value = ageLabels[age],
                            onClick = { picking = true },
                        )
                        if (picking) {
                            SettingsSingleChoiceDialog(
                                title = stringResource(R.string.shonti_kids_age_title, profile.name),
                                options = ageLabels.map { (value, label) -> SettingsPickerOption(value, label) },
                                selectedValue = age,
                                onOptionSelected = {
                                    service.setKidsAge(profile.id, it)
                                    picking = false
                                    refresh++
                                },
                                onDismiss = { picking = false },
                            )
                        }
                    }
                }
            }
        } else {
        val subtitle = when {
            busy -> stringResource(R.string.shonti_debrid_qr_loading)
            result == ShontiBuildService.KidsResult.Failed -> stringResource(R.string.shonti_kids_failed)
            // Signed in, profile PINs live on the account; the local-PIN tip only applies signed out.
            isKids && signedOut && !mainHasPin -> stringResource(R.string.shonti_kids_set_pin_hint)
            isKids -> stringResource(R.string.shonti_kids_locked)
            !signedOut -> stringResource(R.string.shonti_kids_signed_in)
            else -> stringResource(R.string.shonti_kids_description)
        }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_kids_title),
            subtitle = subtitle,
            checked = isKids,
            enabled = !busy && !isKids,
            onToggle = {
                busy = true
                scope.launch {
                    result = service.makeActiveProfileKids()
                    busy = false
                    refresh++
                }
            },
        )
        }
    }
}
