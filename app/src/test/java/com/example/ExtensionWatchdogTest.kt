package com.example

import com.example.browser.ExtensionWatchdog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionWatchdogTest {

    private fun readyWatchdog(): ExtensionWatchdog {
        val watchdog = ExtensionWatchdog()
        assertTrue(watchdog.onInstallStarted(nowMs = 0L))
        val version = watchdog.onSyncSent(nowMs = 10L)
        assertTrue(watchdog.onAck(version, nowMs = 20L))
        assertTrue(watchdog.isReady)
        return watchdog
    }

    @Test
    fun installedIsNotReadyUntilAck() {
        val watchdog = ExtensionWatchdog()
        assertFalse(watchdog.isReady)
        assertTrue(watchdog.onInstallStarted(nowMs = 0L))
        assertFalse(watchdog.isReady)
        val version = watchdog.onSyncSent(nowMs = 10L)
        assertFalse(watchdog.isReady)
        assertTrue(watchdog.onAck(version, nowMs = 20L))
        assertTrue(watchdog.isReady)
    }

    @Test
    fun newSyncDropsReadinessUntilItsAck() {
        val watchdog = readyWatchdog()
        val version = watchdog.onSyncSent(nowMs = 100L)
        assertFalse(watchdog.isReady)
        // An ack for an older version does not cover the new rules.
        assertFalse(watchdog.onAck(version - 1, nowMs = 110L))
        assertFalse(watchdog.isReady)
        assertTrue(watchdog.onAck(version, nowMs = 120L))
        assertTrue(watchdog.isReady)
    }

    @Test
    fun ackCannotPreConfirmFutureSync() {
        val watchdog = readyWatchdog()
        watchdog.onAck(version = 999L, nowMs = 100L)
        val version = watchdog.onSyncSent(nowMs = 110L)
        assertTrue(version < 999L)
        assertFalse(watchdog.isReady)
    }

    @Test
    fun disconnectDegradesAndRetriesAreBounded() {
        val watchdog = readyWatchdog()
        assertTrue(watchdog.onDisconnect(nowMs = 1_000L))
        assertFalse(watchdog.isReady)
        assertEquals(ExtensionWatchdog.State.RECONNECTING, watchdog.state)

        // Three reinstall attempts, each with its own ack window that
        // expires unanswered, then FAILED with no further retries.
        var now = 1_000L
        repeat(3) {
            now += 10_000L
            assertEquals(
                ExtensionWatchdog.TickAction.RETRY_INSTALL,
                watchdog.tick(now)
            )
            now += 10_000L
            watchdog.tick(now)
        }
        assertEquals(ExtensionWatchdog.State.FAILED, watchdog.state)
        assertTrue(watchdog.isFailed)
        assertEquals(
            ExtensionWatchdog.TickAction.NONE,
            watchdog.tick(now + 60_000L)
        )
    }

    @Test
    fun manualRetryAfterFailedResetsAttempts() {
        val watchdog = readyWatchdog()
        watchdog.onDisconnect(nowMs = 0L)
        var now = 0L
        repeat(3) {
            now += 10_000L
            watchdog.tick(now)
            now += 10_000L
            watchdog.tick(now)
        }
        assertTrue(watchdog.isFailed)
        assertTrue(watchdog.onInstallStarted(now, manualRetry = true))
        assertEquals(0, watchdog.reconnectAttempts)
        val version = watchdog.onSyncSent(now + 10L)
        assertTrue(watchdog.onAck(version, now + 20L))
        assertTrue(watchdog.isReady)
    }

    @Test
    fun ackTimeoutDuringInstallIsNotReady() {
        val watchdog = ExtensionWatchdog()
        watchdog.onInstallStarted(nowMs = 0L)
        watchdog.onSyncSent(nowMs = 0L)
        var incident = false
        watchdog.tick(nowMs = 9_000L) { incident = true }
        assertTrue(incident)
        assertFalse(watchdog.isReady)
        assertEquals(ExtensionWatchdog.State.RECONNECTING, watchdog.state)
    }

    @Test
    fun lateAckRecoversReconnecting() {
        val watchdog = readyWatchdog()
        watchdog.onDisconnect(nowMs = 1_000L)
        assertFalse(watchdog.isReady)
        // Port reconnected on its own: new sync + ack restores READY
        // without waiting for the reinstall timer.
        val version = watchdog.onSyncSent(nowMs = 1_500L)
        assertTrue(watchdog.onAck(version, nowMs = 1_600L))
        assertTrue(watchdog.isReady)
        assertEquals(0, watchdog.reconnectAttempts)
    }

    @Test
    fun pingPongWatchdogDetectsSilentBackground() {
        val watchdog = readyWatchdog()
        // No ping before the interval.
        assertEquals(
            ExtensionWatchdog.TickAction.NONE,
            watchdog.tick(nowMs = 10_000L)
        )
        assertEquals(
            ExtensionWatchdog.TickAction.SEND_PING,
            watchdog.tick(nowMs = 21_000L)
        )
        // Pong in time keeps it ready.
        watchdog.onPong(nowMs = 22_000L)
        assertTrue(watchdog.isReady)
        // Next ping goes unanswered past the pong timeout: degrade.
        assertEquals(
            ExtensionWatchdog.TickAction.SEND_PING,
            watchdog.tick(nowMs = 43_000L)
        )
        var incident = false
        watchdog.tick(nowMs = 50_000L) { incident = true }
        assertTrue(incident)
        assertFalse(watchdog.isReady)
        assertEquals(ExtensionWatchdog.State.RECONNECTING, watchdog.state)
    }

    @Test
    fun installFailureUsesBoundedRetryPath() {
        val watchdog = ExtensionWatchdog()
        watchdog.onInstallStarted(nowMs = 0L)
        assertTrue(watchdog.onInstallFailed(nowMs = 100L))
        assertEquals(ExtensionWatchdog.State.RECONNECTING, watchdog.state)
        assertEquals(
            ExtensionWatchdog.TickAction.RETRY_INSTALL,
            watchdog.tick(nowMs = 2_000L)
        )
    }
}
