package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ContinueWatchingRatingsTimeoutTest {

    @Test
    fun `lookups that never answer return the items unchanged after the limit`() = runTest(timeout = 5.seconds) {
        val result = enrichWithin(listOf("a", "b"), 4_000) { awaitCancellation() }

        assertEquals(listOf("a", "b"), result)
        assertEquals(4_000, currentTime)
    }

    @Test
    fun `a stuck lookup keeps the results that did arrive`() = runTest(timeout = 5.seconds) {
        val result = enrichWithin(listOf("stuck", "fast"), 4_000) {
            if (it == "stuck") awaitCancellation()
            delay(100)
            "$it rated"
        }

        assertEquals(listOf("stuck", "fast rated"), result)
    }

    @Test
    fun `cancelling the caller propagates`() = runTest(timeout = 5.seconds) {
        var returned = false
        var cancelledLookups = 0
        val caller = launch {
            enrichWithin(listOf("a", "b"), 4_000) {
                try {
                    awaitCancellation()
                } finally {
                    cancelledLookups++
                }
            }
            returned = true
        }
        advanceTimeBy(1_000)
        runCurrent()
        caller.cancelAndJoin()

        assertFalse(returned)
        assertEquals(2, cancelledLookups)
    }
}
