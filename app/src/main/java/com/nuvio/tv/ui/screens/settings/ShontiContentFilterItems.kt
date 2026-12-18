@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.shonti.ShontiBuildEntryPoint
import com.nuvio.tv.shonti.ShontiContentFilter
import com.nuvio.tv.shonti.ShontiContentFilterUi
import com.nuvio.tv.shonti.heEn
import dagger.hilt.android.EntryPointAccessors

/**
 * ShontiNuvio: per-profile content filter (idea from Nuvio KE), set from the main profile only: filter packs, own
 * blocked words and titles hidden by hand. Other profiles see nothing here, so a child can't turn it off.
 */
internal fun LazyListScope.shontiContentFilterItems() {
    item(key = "shonti_content_filter") {
        val context = LocalContext.current
        val service = remember {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java).shontiBuildService()
        }
        remember { ShontiContentFilter.init(context) }
        val activeId by service.activeProfileIdFlow.collectAsState()
        val version by ShontiContentFilter.version.collectAsState()
        if (activeId != 1) return@item
        val profiles = remember(version) { service.allProfiles().filter { it.id != 1 } }
        if (profiles.isEmpty()) return@item
        Column {
            profiles.forEach { profile ->
                val count = remember(version, profile.id) { ShontiContentFilter.summary(profile.id) }
                SettingsActionRow(
                    title = heEn("סינון תוכן: ${profile.name}", "Content filter: ${profile.name}"),
                    subtitle = heEn(
                        "אימה, אלימות, סמים ועוד, מילים חסומות משלך, וכותרים שהוסתרו מהפרופיל",
                        "Horror, violence, drugs and more, your own blocked words, and titles hidden from this profile"
                    ),
                    value = if (count == 0) heEn("כבוי", "Off") else heEn("$count פעילים", "$count on"),
                    onClick = { ShontiContentFilterUi.editProfile.value = profile.id },
                )
            }
        }
    }
}
