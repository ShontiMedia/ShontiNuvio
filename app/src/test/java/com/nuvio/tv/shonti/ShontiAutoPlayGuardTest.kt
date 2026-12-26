package com.nuvio.tv.shonti

import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShontiAutoPlayGuardTest {
    @Test
    fun `cinema recordings, screeners and samples are poor copies`() {
        listOf(
            "Some.Movie.2026.1080p.HDTS.x264.mkv",
            "Some.Movie.2026.HDCAM.mkv",
            "Some Movie 2026 CAM",
            "Some.Movie.2026.TS.x264.mkv",
            "Some.Movie.2026.1080p.TELESYNC.mkv",
            "Some.Movie.2026.DVDScr.avi",
            "4K source\n🎥 CAM\n💾 2.1 GB",
            "Some.Movie.2026.1080p.WEB-DL.sample.mkv",
            "sample-some.movie.2026.1080p.mkv",
        ).forEach { assertTrue(it, ShontiAutoPlayGuard.isPoorCopy(stream(it))) }
    }

    @Test
    fun `ordinary releases are not poor copies`() {
        listOf(
            "Some.Movie.2026.1080p.WEB-DL.DDP5.1.mkv",
            "Cam.2018.1080p.WEBRip.x264.mkv",
            "Cam 2018 1080p",
            "Some Movie 2026 1080p recording.ts",
            "Some.Movie.2026.2160p.BluRay.REMUX.DTS-HD.MA.TrueHD.7.1.mkv",
            "Free Sample 2012 1080p BluRay.mkv",
            "Some.Movie.2026.HDTV.1080p.mkv",
            "ערוצי ישראל\nפרק 3",
            "720p",
        ).forEach { assertFalse(it, ShontiAutoPlayGuard.isPoorCopy(stream(it))) }
    }

    @Test
    fun `messages of add-ons are notices, videos are not`() {
        listOf(
            "Please configure the add-on",
            "❤️ Support the project\nko-fi.com/example",
            "Join our Discord",
            "Your token has expired",
            "⚠️ Error: something went wrong",
            "No streams found",
            "לא נמצאו מקורות",
        ).forEach { assertTrue(it, ShontiAutoPlayGuard.isNotice(stream(it))) }
        listOf(
            "Some.Movie.2026.1080p.WEB-DL.mkv\nJoin our Telegram",
            "The Error of Judgement",
            "Donnie Brasco",
            "ערוצי ישראל\nפרק 3",
            "Server 2",
            "Expired 2.4 GB",
        ).forEach { assertFalse(it, ShontiAutoPlayGuard.isNotice(stream(it))) }
        assertFalse(ShontiAutoPlayGuard.isNotice(stream("No streams found").copy(infoHash = "a".repeat(40))))
    }

    @Test
    fun `first source skips notices and cinema recordings, and takes them when nothing else is there`() {
        val notice = stream("Please configure the add-on")
        val cam = stream("Some.Movie.2026.HDCAM.mkv")
        val good = stream("Some.Movie.2026.720p.WEB-DL.mkv")
        val better = stream("Some.Movie.2026.2160p.WEB-DL.mkv")
        assertEquals(good, pick(listOf(notice, cam, good, better)))
        assertEquals(cam, pick(listOf(notice, cam)))
        assertEquals(notice, pick(listOf(notice)))
    }

    @Test
    fun `regex choice also prefers a proper copy`() {
        val cam = stream("Some.Movie.2026.1080p.HDTS.mkv")
        val good = stream("Some.Movie.2026.1080p.WEB-DL.mkv")
        val other = stream("Some.Movie.2026.720p.WEB-DL.mkv")
        assertEquals(good, pick(listOf(cam, other, good), StreamAutoPlayMode.REGEX_MATCH, "1080p"))
        assertEquals(cam, pick(listOf(cam, other), StreamAutoPlayMode.REGEX_MATCH, "1080p"))
    }

    private fun pick(
        streams: List<Stream>,
        mode: StreamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
        regex: String = ""
    ) = StreamAutoPlaySelector.selectAutoPlayStream(
        streams = streams,
        mode = mode,
        regexPattern = regex,
        source = StreamAutoPlaySource.ALL_SOURCES,
        installedAddonNames = setOf("AddonA"),
        selectedAddons = emptySet(),
        selectedPlugins = emptySet()
    )

    private fun stream(text: String) = Stream(
        name = "AddonA",
        title = text,
        description = null,
        url = "https://example.com/${text.hashCode()}",
        ytId = null,
        infoHash = null,
        fileIdx = null,
        externalUrl = null,
        behaviorHints = StreamBehaviorHints(
            notWebReady = null,
            bingeGroup = null,
            countryWhitelist = null,
            proxyHeaders = null
        ),
        addonName = "AddonA",
        addonLogo = null
    )
}
