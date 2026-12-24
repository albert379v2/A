package com.example

import com.example.browser.CheckStatus
import com.example.browser.IpCrossCheck
import com.example.browser.SessionCheckItem
import com.example.browser.SessionHealthEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionHealthScoringTest {

    private fun item(status: CheckStatus) = SessionCheckItem(
        id = "x",
        title = "x",
        statusLabel = "x",
        detail = "x",
        status = status
    )

    @Test
    fun unknownChecksAreExcludedNotAveragedIn() {
        // 1 GOOD + 1 WARNING verified, 5 UNKNOWN: score is over the 2
        // verified checks only, never diluted or inflated by missing data.
        val checks = listOf(item(CheckStatus.GOOD), item(CheckStatus.WARNING)) +
            List(5) { item(CheckStatus.UNKNOWN) }
        assertEquals(75, SessionHealthEvaluator.scoreFromChecks(checks))
    }

    @Test
    fun noVerifiedChecksMeansNoScore() {
        assertNull(
            SessionHealthEvaluator.scoreFromChecks(
                listOf(item(CheckStatus.UNKNOWN), item(CheckStatus.UNKNOWN))
            )
        )
        assertNull(SessionHealthEvaluator.scoreFromChecks(emptyList()))
    }

    @Test
    fun badChecksScoreZero() {
        assertEquals(
            0,
            SessionHealthEvaluator.scoreFromChecks(
                listOf(item(CheckStatus.BAD), item(CheckStatus.BAD))
            )
        )
    }

    @Test
    fun crossCheckMatchesMismatchesAndUnverified() {
        assertEquals(
            IpCrossCheck.MATCH,
            SessionHealthEvaluator.crossCheckIps("203.0.113.7", "203.0.113.7")
        )
        assertEquals(
            IpCrossCheck.MISMATCH,
            SessionHealthEvaluator.crossCheckIps("203.0.113.7", "198.51.100.9")
        )
        assertEquals(
            IpCrossCheck.UNVERIFIED,
            SessionHealthEvaluator.crossCheckIps("203.0.113.7", null)
        )
        assertEquals(
            IpCrossCheck.UNVERIFIED,
            SessionHealthEvaluator.crossCheckIps(null, "198.51.100.9")
        )
        assertEquals(
            IpCrossCheck.UNVERIFIED,
            SessionHealthEvaluator.crossCheckIps("", "  ")
        )
    }

    @Test
    fun cacheIsStaleAfterTtl() {
        val now = 10_000_000_000L
        assertFalse(SessionHealthEvaluator.isStale(now - 30 * 60 * 1000L, now))
        assertTrue(
            SessionHealthEvaluator.isStale(
                now - SessionHealthEvaluator.CACHE_TTL_MS - 1,
                now
            )
        )
        assertTrue(SessionHealthEvaluator.isStale(0L, now))
    }

    @Test
    fun medianLatencyIgnoresOutliers() {
        assertEquals(120L, SessionHealthEvaluator.medianLatencyMs(listOf(900L, 100L, 120L)))
        assertEquals(100L, SessionHealthEvaluator.medianLatencyMs(listOf(100L)))
        assertEquals(0L, SessionHealthEvaluator.medianLatencyMs(emptyList()))
    }
}
