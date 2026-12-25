package com.nuvio.app.features.livetv

/**
 * ShontiNuvio: the list the player's previous / next channel arrows walk through: the one the
 * viewer picked the channel from (a category, favourites, a search), in the order it was shown.
 */
object LiveTvZapList {
    private var browsedIds: List<String> = emptyList()

    fun remember(channels: List<LiveTvChannel>) {
        browsedIds = channels.map { it.id }
    }

    /** The channel [step] places from [currentId] among [channels], or null when there is none. */
    fun neighbour(channels: List<LiveTvChannel>, currentId: String, step: Int): LiveTvChannel? =
        liveTvZapNeighbour(channels, browsedIds, currentId, step)
}

/**
 * Walks [browsedIds] when it holds the current channel, else the channels of its category, else all
 * of them by name. After the last channel comes the first one.
 */
internal fun liveTvZapNeighbour(
    channels: List<LiveTvChannel>,
    browsedIds: List<String>,
    currentId: String,
    step: Int,
): LiveTvChannel? {
    val current = channels.firstOrNull { it.id == currentId } ?: return null
    fun byName(list: List<LiveTvChannel>) = list.sortedBy { it.name.lowercase() }

    val browsed = if (currentId in browsedIds) {
        val byId = channels.associateBy { it.id }
        browsedIds.distinct().mapNotNull(byId::get)
    } else {
        emptyList()
    }
    val group = liveTvGroupKey(current)
    val list = browsed.takeIf { it.size > 1 }
        ?: byName(channels.filter { liveTvGroupKey(it).equals(group, ignoreCase = true) }).takeIf { it.size > 1 }
        ?: byName(channels)
    if (list.size < 2) return null
    return list[(list.indexOfFirst { it.id == currentId } + step).mod(list.size)]
}
