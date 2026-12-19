package com.nuvio.tv.reshaped.sync

import com.nuvio.tv.core.tracking.TrackingListStatus
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.SavedLibraryItem
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class PersonalSectionsTest {
    private fun film(id: String, logo: String? = null) = SavedLibraryItem(
        id = id, type = "movie", name = "Film $id", poster = "p", posterShape = PosterShape.POSTER, background = null,
        description = null, releaseInfo = "2026", imdbRating = 7.5f, genres = listOf("Drama"), addonBaseUrl = null,
        logo = logo, addedAt = 5L,
    )

    private fun progress(id: String, at: Long, position: Long, poster: String? = null) = WatchProgress(
        contentId = id, contentType = "movie", name = id, poster = poster, backdrop = null, logo = null, videoId = id,
        season = null, episode = null, episodeTitle = null, position = position, duration = 100_000, lastWatched = at,
    )

    private fun watched(id: String) = WatchedItem(contentId = id, contentType = "series", title = id, season = 1, episode = 2, watchedAt = 9)

    /** One TV: what it has, and what it last synced. Follows ReshapedSync's round. */
    private class Tv(var data: PersonalData) {
        var base: SyncSections = emptyMap()
        var joined: Set<String> = emptySet()

        fun wipe(data: PersonalData) { this.data = data; base = emptyMap(); joined = emptySet() }

        fun round(remote: SyncSections, clock: Long): SyncSections {
            val known = base.filterKeys { it in joined }
            val sections = PersonalSections.toSections(1, data, known)
            val now = SyncDoc.stampTime(clock, known, remote)
            val local = PersonalSections.settle(SyncDoc.stamp(known, sections, now), remote, sections.keys, joined, now)
            val merged = SyncDoc.prune(SyncDoc.merge(local, remote), now)
            val c = PersonalSections.changes(1, data, merged)
            data = PersonalData(
                library = data.library?.let { it - c.libraryRemoved.map(PersonalSections::libraryKey).toSet() + c.libraryAdded.associateBy(PersonalSections::libraryKey) + c.libraryStatusChanged.associateBy(PersonalSections::libraryKey) },
                progress = data.progress?.let { it - c.progressRemoved.toSet() + c.progressChanged },
                watched = data.watched?.let { it - c.watchedRemoved.map(PersonalSections::watchedKey).toSet() + c.watchedAdded.associateBy(PersonalSections::watchedKey) },
                addons = data.addons?.let { it - c.addonsRemoved.toSet() + c.addonsChanged },
            )
            base = SyncDoc.decode(SyncDoc.encode(merged))
            joined = sections.keys
            return base
        }
    }

    private fun data(
        films: List<SavedLibraryItem> = emptyList(),
        progress: List<WatchProgress> = emptyList(),
        watched: List<WatchedItem> = emptyList(),
        addons: Map<String, PersonalAddon> = emptyMap(),
    ) = PersonalData(
        films.associateBy(PersonalSections::libraryKey), progress.associateBy { it.contentId },
        watched.associateBy(PersonalSections::watchedKey), addons,
    )

    private val own = mapOf("https://a.example" to PersonalAddon(true, "Mine"), "https://b.example" to PersonalAddon(false, null))

    @Test
    fun everythingComesBackAfterAReinstall() {
        val full = data(listOf(film("a"), film("b")), listOf(progress("a", 10, 500)), listOf(watched("s")), own)
        val tv = Tv(full)
        val file = tv.round(emptyMap(), 1_000)
        tv.wipe(data())
        val after = tv.round(file, 2_000)
        assertEquals(full, tv.data)
        assertEquals(file, after)
    }

    @Test
    fun removalReachesTheOtherTvAndStays() {
        val one = Tv(data(listOf(film("a"), film("b")), watched = listOf(watched("s"))))
        var file = one.round(emptyMap(), 1_000)
        val two = Tv(data())
        file = two.round(file, 2_000)
        one.data = data(listOf(film("a")))
        file = one.round(file, 3_000)
        file = two.round(file, 4_000)
        assertEquals(setOf("movie:a"), two.data.library!!.keys)
        assertTrue(two.data.watched!!.isEmpty())
        one.round(file, 5_000)
        assertEquals(setOf("movie:a"), one.data.library!!.keys)
    }

    @Test
    fun laterWatchWinsWhicheverTvSyncsLast() {
        val one = Tv(data(progress = listOf(progress("a", 10, 100))))
        var file = one.round(emptyMap(), 1_000)
        val two = Tv(data())
        file = two.round(file, 1_100)
        // TV one was watched earlier but syncs after TV two.
        one.data = data(progress = listOf(progress("a", 20, 200)))
        two.data = data(progress = listOf(progress("a", 30, 300)))
        file = two.round(file, 2_000)
        file = one.round(file, 3_000)
        assertEquals(300, one.data.progress!!["a"]!!.position)
        two.round(file, 4_000)
        assertEquals(300, two.data.progress!!["a"]!!.position)
    }

    @Test
    fun ownArtworkIsNotAnEdit() {
        val one = Tv(data(listOf(film("a", "logo1")), listOf(progress("a", 10, 100, "p1"))))
        val file = one.round(emptyMap(), 1_000)
        val two = Tv(data(listOf(film("a", "logo2")), listOf(progress("a", 10, 100, "p2"))))
        val second = two.round(file, 2_000)
        assertEquals(file, second)
        two.data = data(listOf(film("a", "logo3")), listOf(progress("a", 10, 100, "p3")))
        assertEquals(second, two.round(second, 3_000))
    }

    @Test
    fun signingOutOfAnAccountThatEmptiedTheTvDeletesNothing() {
        val one = Tv(data(listOf(film("a")), listOf(progress("a", 10, 100))))
        val file = one.round(emptyMap(), 1_000)
        // An account signed in (joined cleared), then signing out emptied the TV.
        one.joined = emptySet()
        one.data = data()
        val after = one.round(file, 2_000)
        assertEquals(file, after)
        assertEquals(setOf("movie:a"), one.data.library!!.keys)
    }

    @Test
    fun partHeldByATrackingServiceIsLeftAlone() {
        val one = Tv(data(listOf(film("a")), listOf(progress("a", 10, 100)), listOf(watched("s"))))
        val file = one.round(emptyMap(), 1_000)
        one.data = one.data.copy(progress = null, watched = null)
        val after = one.round(file, 2_000)
        assertEquals(file, after)
        assertFalse(PersonalSections.progress(1) in one.joined)
        // Back to this TV's own list, which the service had emptied.
        one.data = one.data.copy(progress = emptyMap(), watched = emptyMap())
        one.round(after, 3_000)
        assertEquals(setOf("a"), one.data.progress!!.keys)
    }

    @Test
    fun joiningKeepsWhatThisTvHasButNotAnAddonRemovedBefore() {
        val one = Tv(data(listOf(film("a")), addons = own))
        var file = one.round(emptyMap(), 1_000)
        one.data = data()
        file = one.round(file, 2_000)
        val two = Tv(data(listOf(film("a")), addons = own))
        two.round(file, 3_000)
        assertEquals(setOf("movie:a"), two.data.library!!.keys)
        assertTrue(two.data.addons!!.isEmpty())
    }

    @Test
    fun entryThisVersionCannotReadStaysInTheFile() {
        val section = PersonalSections.library(1)
        val odd = SyncEntry(JsonObject(mapOf("future" to JsonPrimitive(1))), 500)
        val file: SyncSections = mapOf(section to mapOf("movie:x" to odd))
        val tv = Tv(data())
        val first = tv.round(file, 1_000)
        val second = tv.round(first, 2_000)
        assertEquals(odd, second[section]!!["movie:x"])
        assertTrue(tv.data.library!!.isEmpty())
    }

    @Test
    fun laterStatusWinsAndKeepsTheTvsOwnArtwork() {
        fun status(s: TrackingListStatus, at: Long, logo: String? = null) = film("a", logo).copy(status = s, statusUpdatedAt = at)
        val one = Tv(data(listOf(status(TrackingListStatus.PLAN_TO_WATCH, 10))))
        var file = one.round(emptyMap(), 1_000)
        val two = Tv(data(listOf(status(TrackingListStatus.PLAN_TO_WATCH, 10, "own"))))
        file = two.round(file, 1_100)
        two.data = data(listOf(status(TrackingListStatus.COMPLETED, 30, "own")))
        one.data = data(listOf(status(TrackingListStatus.DROPPED, 20)))
        file = two.round(file, 2_000)
        file = one.round(file, 3_000)
        assertEquals(TrackingListStatus.COMPLETED, one.data.library!!.values.single().status)
        val c = PersonalSections.changes(1, data(listOf(status(TrackingListStatus.DROPPED, 20))), file)
        assertEquals(30, c.libraryStatusChanged.single().statusUpdatedAt)
        assertTrue(c.libraryAdded.isEmpty())
        assertEquals(file, two.round(file, 4_000))
    }

    @Test
    fun profilesStayApart() {
        val file = Tv(data(listOf(film("a")))).round(emptyMap(), 1_000)
        assertTrue(PersonalSections.changes(2, data(), file).libraryAdded.isEmpty())
    }
}
