package com.nuvio.tv.shonti.music

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicOfflinePolicyTest {
    private var now = 1_000L
    private var offline = false
    private val policy = MusicOfflinePolicy({ offline }, { now })

    private fun retries() = policy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA)

    @Test fun withANetworkErrorsGoTheUsualWay() {
        assertTrue(retries() < 10)
        assertFalse(policy.isWaiting())
    }

    @Test fun offlineItWaitsAndForAMomentAfterThat() {
        offline = true
        assertEquals(Int.MAX_VALUE, retries())
        assertTrue(policy.isWaiting())
        offline = false
        now += 1_000
        assertEquals(Int.MAX_VALUE, retries())
        now += MusicOfflinePolicy.BACK_ONLINE_MS
        assertTrue(retries() < 10)
        assertFalse(policy.isWaiting())
    }

    @Test fun aLongTimeOfflineEndsTheWaitAndTheNextOneStartsAfresh() {
        offline = true
        repeat((MusicOfflinePolicy.MAX_WAIT_MS / 1_000).toInt()) {
            assertEquals(Int.MAX_VALUE, retries())
            now += 1_000
        }
        assertTrue(retries() < 10)
        offline = false
        now += MusicOfflinePolicy.BACK_ONLINE_MS
        retries()
        offline = true
        now += 1_000
        assertEquals(Int.MAX_VALUE, retries())
    }
}
