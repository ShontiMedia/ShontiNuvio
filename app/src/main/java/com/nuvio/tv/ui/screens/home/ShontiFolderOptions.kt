@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.East
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.West
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.shonti.ShontiBuildEntryPoint
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.NavigationSettingsItem
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

/** ShontiNuvio: a long-pressed Home folder (its row's collection + the folder itself). */
data class ShontiFolderTarget(val collectionId: String, val collectionTitle: String, val folderId: String)

/** Set by HomeScreen; ModernHomeRows calls it on a folder long-press. Null = no menu. */
val LocalShontiFolderLongPress = compositionLocalOf<((ShontiFolderTarget) -> Unit)?> { null }

@Composable
internal fun ShontiFolderOptionsDialog(
    target: ShontiFolderTarget,
    viewModel: HomeViewModel,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val service = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java).shontiBuildService()
    }
    val scope = rememberCoroutineScope()
    NuvioDialog(
        onDismiss = onDismiss,
        title = target.collectionTitle,
        subtitle = stringResource(R.string.shonti_folder_menu_subtitle),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
        ) {
            NavigationSettingsItem(
                icon = Icons.Default.East,
                title = stringResource(R.string.shonti_folder_move_forward),
                subtitle = stringResource(R.string.shonti_folder_move_in_row),
                onClick = { scope.launch { service.moveFolder(target.collectionId, target.folderId, -1) } },
            )
            NavigationSettingsItem(
                icon = Icons.Default.West,
                title = stringResource(R.string.shonti_folder_move_back),
                subtitle = stringResource(R.string.shonti_folder_move_in_row),
                onClick = { scope.launch { service.moveFolder(target.collectionId, target.folderId, 1) } },
            )
            NavigationSettingsItem(
                icon = Icons.Default.ArrowUpward,
                title = stringResource(R.string.shonti_row_move_up),
                subtitle = stringResource(R.string.shonti_row_move_subtitle),
                onClick = { viewModel.shontiMoveCollectionRow(target.collectionId, -1) },
            )
            NavigationSettingsItem(
                icon = Icons.Default.ArrowDownward,
                title = stringResource(R.string.shonti_row_move_down),
                subtitle = stringResource(R.string.shonti_row_move_subtitle),
                onClick = { viewModel.shontiMoveCollectionRow(target.collectionId, 1) },
            )
            NavigationSettingsItem(
                icon = Icons.Default.VisibilityOff,
                title = stringResource(R.string.shonti_row_hide),
                subtitle = stringResource(R.string.shonti_row_hide_subtitle),
                onClick = {
                    viewModel.shontiHideCollectionRow(target.collectionId)
                    onDismiss()
                },
            )
        }
    }
}
