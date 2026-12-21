package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.Locale

class ShontiReleaseCardTest {
    private val saved = Locale.getDefault()

    @Before fun hebrewApp() = Locale.setDefault(Locale.forLanguageTag("he"))

    @After fun restore() = Locale.setDefault(saved)

    private fun video(title: String, addon: String = "Shonti") = Stream(
        name = "RD ⚡", title = title, description = "💬 כתוביות שונטי מוכנות", url = "https://x/$title.mkv", ytId = null,
        infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null, addonName = addon, addonLogo = null,
    )

    private fun card(addon: String = "Shonti") = Stream(
        name = "מתי יגיע לרשת?", title = null, description = "🍿 תאריך יציאה לקולנוע: 20/08/2026",
        url = null, ytId = null, infoHash = null, fileIdx = null, externalUrl = "https://t.me/MoviesOnlineDates/2206",
        behaviorHints = null, addonName = addon, addonLogo = null,
    )

    @Test fun recognisesTheCardOnly() {
        assertTrue(ShontiReleaseCard.isReleaseCard(card()))
        assertFalse(ShontiReleaseCard.isReleaseCard(video("a")))
    }

    @Test fun cardMovesToTopOfItsAddon() {
        val g = AddonStreams("Shonti", null, listOf(video("a"), video("b"), card()))
        val out = ShontiReleaseCard.pinFirst(listOf(g))
        assertEquals(listOf("מתי יגיע לרשת?", "RD ⚡", "RD ⚡"), out[0].streams.map { it.name })
        assertEquals("a", out[0].streams[1].title)
    }

    @Test fun cardOnlyAddonMovesFirst() {
        val a = AddonStreams("Shonti", null, listOf(video("a")))
        val b = AddonStreams("מתי יגיע לרשת?", null, listOf(card("מתי יגיע לרשת?")))
        val out = ShontiReleaseCard.pinFirst(listOf(a, b))
        assertEquals(listOf("מתי יגיע לרשת?", "Shonti"), out.map { it.addonName })
    }

    @Test fun cardShownOnceAcrossAddons() {
        val debrid = AddonStreams("Shonti Debrid", null, listOf(video("a", "Shonti Debrid"), card("Shonti Debrid")))
        val mobile = AddonStreams("Shonti Mobile", null, listOf(card("Shonti Mobile"), video("b", "Shonti Mobile")))
        val free = AddonStreams("Shonti Free", null, listOf(card("Shonti Free")))
        val out = ShontiReleaseCard.pinFirst(listOf(debrid, mobile, free))
        assertEquals(1, out.sumOf { g -> g.streams.count(ShontiReleaseCard::isReleaseCard) })
        assertEquals(listOf("Shonti Debrid", "Shonti Mobile"), out.map { it.addonName })
        assertEquals("מתי יגיע לרשת?", out[0].streams[0].name)
        assertEquals(listOf("b"), out[1].streams.map { it.title })
    }

    @Test fun noCardNoChange() {
        val groups = listOf(AddonStreams("Shonti", null, listOf(video("a"), video("b"))))
        assertTrue(ShontiReleaseCard.pinFirst(groups) === groups)
    }

    @Test fun englishAppShowsTheCardInEnglish() {
        Locale.setDefault(Locale.ENGLISH)
        val b = AddonStreams("מתי יגיע לרשת?", null, listOf(card("מתי יגיע לרשת?")))
        val out = ShontiReleaseCard.pinFirst(listOf(b))
        assertEquals("When will it be online?", out[0].addonName)
        assertEquals("When will it be online?", out[0].streams[0].name)
        assertEquals("🍿 In cinemas: 20/08/2026", out[0].streams[0].description)
        assertTrue(ShontiReleaseCard.isReleaseCard(out[0].streams[0]))
    }
}
