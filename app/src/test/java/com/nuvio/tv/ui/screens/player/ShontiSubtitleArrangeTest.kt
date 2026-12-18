package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle
import org.junit.Assert.assertEquals
import org.junit.Test

class ShontiSubtitleArrangeTest {
    private fun sub(addon: String, label: String, url: String = "https://$addon/${label.hashCode()}.srt") =
        Subtitle(id = label, url = url, lang = "he", addonName = addon, addonLogo = null, label = label)

    @Test fun sameSubtitleFromSeveralAddonsShowsOnce() {
        val a = sub("Shonti Data", "עברית · Ktuvit · Movie.2024.1080p.BluRay.x264-GRP")
        val b = sub("Shonti Debrid", "עברית · Ktuvit · Movie.2024.1080p.BluRay.x264-GRP")
        val c = sub("Shonti Data", "עברית · OpenSubtitles · Movie.2024.WEB-DL")
        assertEquals(listOf(a, c), ShontiSubtitleArrange.arrange(listOf(a, b, c), null))
    }

    @Test fun matchPercentThenReleaseTypeWins() {
        val bluray = sub("Shonti Data", "עברית · Ktuvit · Movie.2024.1080p.BluRay")
        val web = sub("Shonti Data", "עברית · Wizdom · 55% · Movie.2024.1080p.WEB-DL")
        assertEquals(listOf(web, bluray), ShontiSubtitleArrange.arrange(listOf(bluray, web), "Movie.2024.1080p.WEB-DL.DDP5.1-FLUX.mkv"))
        val web2 = sub("Shonti Data", "עברית · Ktuvit · Movie.2024.1080p.WEB-DL")
        assertEquals(listOf(web2, bluray), ShontiSubtitleArrange.arrange(listOf(bluray, web2), "Movie.2024.1080p.WEB-DL.DDP5.1-FLUX.mkv"))
    }
}
