package com.nuvio.app.core.network

import kotlin.test.Test
import kotlin.test.assertEquals

class NetworkConditionRecheckTest {

    @Test
    fun `only a lost connection is checked again`() {
        assertEquals(
            setOf(NetworkCondition.NoInternet, NetworkCondition.ServersUnreachable),
            NetworkCondition.entries.filter { it.needsRecheck() }.toSet(),
        )
    }
}
