package com.nuvio.tv.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/** A logo that is already stored shows within this time, so its name doesn't flash first. */
private const val NAME_DELAY_MS = 300L

/**
 * ShontiNuvio: a title's logo, or its name as text ([title]) when there is no logo, when it fails, and also while it
 * is still loading. On a slow connection the name's place used to stay empty until the logo arrived.
 *
 * @param logo the logo's address (blank = none)
 * @param model what to load for it, when it isn't the address itself
 */
@Composable
internal fun LogoOrTitle(
    logo: String?,
    name: String,
    logoModifier: Modifier,
    modifier: Modifier = Modifier,
    model: Any? = logo,
    alignment: Alignment = Alignment.CenterStart,
    title: @Composable () -> Unit,
) {
    val hasLogo = !logo.isNullOrBlank()
    var failed by remember(logo) { mutableStateOf(false) }
    var drawn by remember(logo) { mutableStateOf(false) }
    var waited by remember(logo) { mutableStateOf(false) }
    if (hasLogo) {
        LaunchedEffect(logo) {
            delay(NAME_DELAY_MS)
            waited = true
        }
    }
    Box(modifier, contentAlignment = alignment) {
        if (!hasLogo || failed || (waited && !drawn)) title()
        if (hasLogo && !failed) {
            AsyncImage(
                model = model,
                contentDescription = name,
                onSuccess = { drawn = true },
                onError = { failed = true },
                modifier = logoModifier,
                contentScale = ContentScale.Fit,
                alignment = alignment,
            )
        }
    }
}
