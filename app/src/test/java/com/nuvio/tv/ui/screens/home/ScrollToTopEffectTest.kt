package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScrollToTopEffectTest {
    private class NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }

    private var trigger by mutableIntStateOf(0)
    private var onHome by mutableStateOf(true)
    private var scrolls = 0

    /** Home with the effect, taken off and put back by [onHome]; [frame] lets it catch up. */
    private fun homeTest(body: TestScope.(frame: () -> Unit) -> Unit) = runTest {
        val clock = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + clock)
        val running = launch(clock, start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(NoNodes(), recomposer)
        var time = 0L
        val frame = {
            Snapshot.sendApplyNotifications()
            runCurrent()
            time += 16_000_000L
            clock.sendFrame(time)
            runCurrent()
        }
        composition.setContent { if (onHome) ScrollToTopEffect(trigger) { scrolls++ } }
        frame()
        body(frame)
        composition.dispose()
        recomposer.cancel()
        running.cancel()
    }

    @Test
    fun `every press on the Home tab scrolls once`() = homeTest { frame ->
        assertEquals(0, scrolls)
        trigger++
        frame()
        assertEquals(1, scrolls)
        trigger++
        frame()
        assertEquals(2, scrolls)
    }

    @Test
    fun `coming back to Home does not repeat an old press`() = homeTest { frame ->
        trigger++
        frame()
        onHome = false
        frame()
        onHome = true
        frame()
        assertEquals(1, scrolls)
        trigger++
        frame()
        assertEquals(2, scrolls)
    }
}
