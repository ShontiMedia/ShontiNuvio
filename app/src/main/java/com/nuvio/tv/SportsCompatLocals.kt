package com.nuvio.tv

import androidx.compose.runtime.compositionLocalOf

/** Opens the side menu (the ported Sports page's Back on its top row). Provided by MainActivity. */
val LocalOpenSidebar = compositionLocalOf<() -> Unit> { {} }
