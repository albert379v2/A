package com.example.browser

/**
 * Política pura de suspensión de pestañas para ahorrar memoria.
 *
 * Solo las pestañas activas mantienen sesión Gecko viva; los perfiles
 * archivados ya duermen en disco y no pasan por aquí. Cuando hay más
 * sesiones vivas que [MAX_LIVE_SESSIONS], se duermen las menos
 * recientemente usadas que no estén protegidas (visible, cargando o
 * con una descarga en curso). Una pestaña dormida sigue contando como
 * activa para el límite de pestañas: no es una archivada.
 */
object TabSuspensionPolicy {

    /** Máximo de sesiones Gecko vivas a la vez en uso normal. */
    const val MAX_LIVE_SESSIONS = 4

    data class LiveTabInfo(
        val tabId: String,
        val lastUsedAtMs: Long,
        /** Visible, cargando, descargando u opener recién usado: no dormir. */
        val isProtected: Boolean = false
    )

    /**
     * Pestañas a dormir, de menos a más recientemente usada, para que
     * queden como máximo [maxLive] sesiones vivas. Si las protegidas ya
     * superan el límite, no se duerme ninguna protegida: el límite es
     * blando frente a la seguridad de no interrumpir al usuario.
     */
    fun tabsToSuspend(
        liveTabs: List<LiveTabInfo>,
        maxLive: Int = MAX_LIVE_SESSIONS
    ): List<String> {
        val excess = liveTabs.size - maxLive.coerceAtLeast(1)
        if (excess <= 0) return emptyList()
        return liveTabs
            .filter { !it.isProtected }
            .sortedBy { it.lastUsedAtMs }
            .take(excess)
            .map { it.tabId }
    }

    /**
     * Objetivo de sesiones vivas ante un aviso de presión de memoria
     * de Android (ComponentCallbacks2.onTrimMemory), o null si el nivel
     * no amerita dormir nada. Presión alta deja solo la visible.
     */
    fun targetLiveSessionsForTrimLevel(level: Int): Int? = when {
        // TRIM_MEMORY_COMPLETE (80) / TRIM_MEMORY_MODERATE (60):
        // el sistema está por matar procesos en segundo plano.
        level >= 60 -> 1
        // TRIM_MEMORY_BACKGROUND (40): la app está en segundo plano y
        // el sistema quiere memoria; conservar visible + una más.
        level >= 40 -> 2
        // TRIM_MEMORY_RUNNING_CRITICAL (15) y UI_HIDDEN (20).
        level >= 15 -> 2
        // TRIM_MEMORY_RUNNING_LOW (10).
        level >= 10 -> 3
        // RUNNING_MODERATE (5) y menores: no dormir nada todavía.
        else -> null
    }
}
