package com.nuvio.tv.livetv.sports

/**
 * Which games the guide is searched for while nobody has Sports open. Searching for all of them goes through the
 * whole guide, which keeps weak TVs busy for a minute or more after every update. There, only your own games are
 * looked for; opening Sports finds the rest. Adapted from Nuvio One (github.com/zoga2o3-ops/Nuvio-One, GPL-3.0).
 */
internal object SportsMatchScope {
    /** Pinned games, games with a reminder or score alerts, and those of the teams and leagues you follow. */
    fun neededGames(
        events: List<SportsEvent>, settings: SportsSettings, follows: SportsFollows, pinnedGames: Collection<String>, now: Long
    ): Set<String> {
        val single = HashSet<String>(pinnedGames)
        follows.reminders.mapTo(single) { it.eventId }
        follows.alertGames.mapTo(single) { it.eventId }
        // Leagues pinned to the Sports bar count as followed, like leagues followed whole.
        val leagues = follows.leagues + follows.pins
        return events.filter { ev ->
            ev.state != GameState.POST && SportsMatchingEvents.inWindow(ev, now) && (ev.id in single ||
                (ev.leagueId !in settings.hiddenLeagues &&
                    (ev.leagueId in leagues || ev.sides.any { follows.followsTeam(ev.leagueId, it.team.id) })))
        }.mapTo(HashSet()) { it.id }
    }

    /** Sports found only in the guide are followed too: it has to be read for them. */
    fun needsGuideListings(follows: SportsFollows, guideOnly: Collection<League>): Boolean =
        follows.words.isNotEmpty() || guideOnly.any { it.id in follows.leagues || it.id in follows.pins }

    /**
     * A partial search's channels put in with the others': its own games are replaced (one with nothing now is
     * dropped), the rest stay as they were while they're still on the schedule, without channels that are gone.
     */
    fun merge(
        before: Map<String, List<ChannelMatch>>, found: Map<String, List<ChannelMatch>>, searched: Set<String>,
        scheduled: Set<String>, hasChannel: (String) -> Boolean
    ): Map<String, List<ChannelMatch>> {
        val out = HashMap<String, List<ChannelMatch>>()
        for ((id, list) in before) {
            if (id in searched || id !in scheduled) continue
            val kept = list.filter { hasChannel(it.channel.key) }
            if (kept.isNotEmpty()) out[id] = kept
        }
        return out + found
    }
}
