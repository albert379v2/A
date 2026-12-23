package com.example.browser

/**
 * Pure state machine for the proxy extension handshake/watchdog.
 *
 * "Installed" is not "alive": the extension only counts as READY after
 * background.js acknowledges, over the native port, that it applied the
 * latest rules version Kotlin sent. A port disconnect, a missing ack, or
 * a missing pong degrades to RECONNECTING (loads for proxy profiles wait,
 * fail-closed) with a bounded number of reinstall attempts, then FAILED
 * (loads are refused) until a manual retry is kicked by navigation.
 *
 * All times are injected (nowMs) so transitions are unit-testable without
 * Android. The owner drives [tick] periodically and performs the actions
 * it returns.
 */
internal class ExtensionWatchdog(
    private val maxReconnectAttempts: Int = 3,
    private val ackTimeoutMs: Long = 8_000L,
    private val pingIntervalMs: Long = 20_000L,
    private val pongTimeoutMs: Long = 6_000L,
    private val retryBackoffMs: LongArray = longArrayOf(1_000L, 2_000L, 4_000L)
) {
    enum class State { NOT_STARTED, INSTALLING, READY, RECONNECTING, FAILED }

    enum class TickAction { NONE, SEND_PING, RETRY_INSTALL }

    var state: State = State.NOT_STARTED
        private set

    /** Latest rules version handed to the extension (0 = nothing sent). */
    var sentRulesVersion: Long = 0L
        private set

    /** Latest rules version background.js confirmed it applied. */
    var ackedRulesVersion: Long = 0L
        private set

    var reconnectAttempts: Int = 0
        private set

    private var ackDeadlineMs: Long = 0L
    private var nextRetryAtMs: Long = 0L
    private var lastAliveAtMs: Long = 0L
    private var pongDeadlineMs: Long = 0L
    private var awaitingPong: Boolean = false

    /**
     * True only when the handshake completed AND the extension confirmed
     * the newest rules. A sync pushed after READY drops readiness until
     * its ack arrives, so a load never races ahead of its own rules.
     */
    val isReady: Boolean
        get() = state == State.READY && sentRulesVersion > 0L &&
            ackedRulesVersion >= sentRulesVersion

    val isFailed: Boolean
        get() = state == State.FAILED

    /**
     * Starts (or manually restarts) installation. Returns false when an
     * install/handshake is already in flight or already ready, so callers
     * do not stack ensureBuiltIn calls.
     */
    fun onInstallStarted(nowMs: Long, manualRetry: Boolean = false): Boolean {
        when (state) {
            State.READY -> if (isReady) return false
            State.INSTALLING -> return false
            State.RECONNECTING -> if (!manualRetry) return false
            State.NOT_STARTED, State.FAILED -> Unit
        }
        if (manualRetry || state == State.NOT_STARTED || state == State.FAILED) {
            reconnectAttempts = 0
        }
        state = State.INSTALLING
        // The handshake must complete within the ack window even if the
        // port never connects: otherwise INSTALLING would wait forever.
        ackDeadlineMs = nowMs + ackTimeoutMs
        nextRetryAtMs = 0L
        awaitingPong = false
        return true
    }

    /**
     * Records a rules sync about to be posted to the port and returns its
     * version. The version only advances when a sync is actually sent, so
     * state changes made while the port is down are covered by the sync
     * pushed on reconnect.
     */
    fun onSyncSent(nowMs: Long): Long {
        sentRulesVersion += 1
        if (state == State.READY || state == State.INSTALLING || state == State.RECONNECTING) {
            ackDeadlineMs = nowMs + ackTimeoutMs
        }
        return sentRulesVersion
    }

    /**
     * background.js confirmed it applied [version]. Returns true when this
     * ack makes the extension ready (handshake completed or caught up).
     * A late ack also recovers RECONNECTING/FAILED: if the extension is
     * demonstrably alive with current rules, refusing loads helps no one.
     */
    fun onAck(version: Long, nowMs: Long): Boolean {
        // Cap at the newest version actually sent: an ack can never
        // pre-confirm a sync that has not happened yet.
        val capped = minOf(version, sentRulesVersion)
        if (capped > ackedRulesVersion) {
            ackedRulesVersion = capped
        }
        lastAliveAtMs = nowMs
        awaitingPong = false
        if (state == State.NOT_STARTED) return false
        val wasReady = isReady
        if (sentRulesVersion > 0L && ackedRulesVersion >= sentRulesVersion) {
            state = State.READY
            reconnectAttempts = 0
            ackDeadlineMs = 0L
            nextRetryAtMs = 0L
        }
        return isReady && !wasReady
    }

    fun onPong(nowMs: Long) {
        lastAliveAtMs = nowMs
        awaitingPong = false
        pongDeadlineMs = 0L
    }

    /**
     * The native port dropped (background died or was restarted). Returns
     * true when this is a new incident worth surfacing to the user.
     */
    fun onDisconnect(nowMs: Long): Boolean {
        if (state == State.NOT_STARTED || state == State.FAILED) return false
        val newIncident = state == State.READY || state == State.INSTALLING
        enterReconnecting(nowMs)
        return newIncident
    }

    /** ensureBuiltIn returned null/threw. Same bounded-retry path. */
    fun onInstallFailed(nowMs: Long): Boolean {
        if (state == State.NOT_STARTED || state == State.FAILED) return false
        val newIncident = state == State.READY || state == State.INSTALLING
        enterReconnecting(nowMs)
        return newIncident
    }

    private fun enterReconnecting(nowMs: Long) {
        awaitingPong = false
        pongDeadlineMs = 0L
        ackDeadlineMs = 0L
        if (reconnectAttempts >= maxReconnectAttempts) {
            state = State.FAILED
            nextRetryAtMs = 0L
            return
        }
        state = State.RECONNECTING
        val backoff = retryBackoffMs[
            reconnectAttempts.coerceIn(0, retryBackoffMs.lastIndex)
        ]
        nextRetryAtMs = nowMs + backoff
    }

    /**
     * Periodic driver. The owner performs the returned action:
     * SEND_PING posts a ping on the port, RETRY_INSTALL re-runs
     * ensureBuiltIn. Ack/pong timeouts are folded into the reconnect
     * path here and reported via [onFailureIncident] exactly once per
     * incident so the owner can warn the user.
     */
    fun tick(nowMs: Long, onFailureIncident: () -> Unit = {}): TickAction {
        when (state) {
            State.INSTALLING, State.RECONNECTING -> {
                if (ackDeadlineMs > 0L && nowMs >= ackDeadlineMs && !isReady) {
                    // Handshake/sync ack never arrived: treat the
                    // extension as unresponsive, not as ready.
                    ackDeadlineMs = 0L
                    val wasInstalling = state == State.INSTALLING
                    enterReconnecting(nowMs)
                    if (wasInstalling) onFailureIncident()
                }
            }
            State.READY -> {
                if (!isReady && ackDeadlineMs > 0L && nowMs >= ackDeadlineMs) {
                    enterReconnecting(nowMs)
                    onFailureIncident()
                    return TickAction.NONE
                }
                if (awaitingPong) {
                    if (nowMs >= pongDeadlineMs) {
                        enterReconnecting(nowMs)
                        onFailureIncident()
                    }
                    return TickAction.NONE
                }
                if (isReady && nowMs - lastAliveAtMs >= pingIntervalMs) {
                    awaitingPong = true
                    pongDeadlineMs = nowMs + pongTimeoutMs
                    return TickAction.SEND_PING
                }
            }
            State.NOT_STARTED, State.FAILED -> Unit
        }
        if (state == State.RECONNECTING && nextRetryAtMs > 0L && nowMs >= nextRetryAtMs) {
            reconnectAttempts += 1
            nextRetryAtMs = 0L
            // Reinstall attempt gets its own handshake window.
            state = State.INSTALLING
            ackDeadlineMs = nowMs + ackTimeoutMs
            return TickAction.RETRY_INSTALL
        }
        return TickAction.NONE
    }
}
