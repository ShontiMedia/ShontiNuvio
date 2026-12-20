package com.nuvio.app.shonti.launcher

/** Pinned apps first (in the order they were pinned), then A to Z. Hidden apps are never pinned. */
internal fun arrangeLauncherApps(
    installed: List<LauncherApp>,
    pinned: List<String>,
    hidden: Set<String>,
): List<LauncherApp> {
    val rank = pinned.withIndex().associate { (index, packageName) -> packageName to index }
    return installed
        .distinctBy { it.packageName }
        .map { app ->
            val isHidden = app.packageName in hidden
            app.copy(hidden = isHidden, pinned = !isHidden && app.packageName in rank)
        }
        .sortedWith(
            compareBy<LauncherApp> { if (it.pinned) rank.getValue(it.packageName) else Int.MAX_VALUE }
                .thenBy { it.label.lowercase() },
        )
}

internal fun decodePackageList(saved: String?): List<String> =
    saved?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
