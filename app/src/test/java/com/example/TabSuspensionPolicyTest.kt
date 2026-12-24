package com.example

import com.example.browser.TabSuspensionPolicy
import com.example.browser.TabSuspensionPolicy.LiveTabInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TabSuspensionPolicyTest {

    private fun tab(id: String, usedAt: Long, protected: Boolean = false) =
        LiveTabInfo(tabId = id, lastUsedAtMs = usedAt, isProtected = protected)

    @Test
    fun underLimitSuspendsNothing() {
        val live = listOf(tab("a", 1), tab("b", 2), tab("c", 3), tab("d", 4))
        assertEquals(emptyList<String>(), TabSuspensionPolicy.tabsToSuspend(live))
    }

    @Test
    fun overLimitSuspendsLeastRecentlyUsedFirst() {
        val live = listOf(
            tab("visible", 60, protected = true),
            tab("vieja", 10),
            tab("media", 30),
            tab("reciente", 50),
            tab("antigua", 20),
            tab("nueva", 40)
        )
        // 6 vivas, límite 4: duermen las 2 menos recientes no protegidas.
        assertEquals(
            listOf("vieja", "antigua"),
            TabSuspensionPolicy.tabsToSuspend(live)
        )
    }

    @Test
    fun neverSuspendsProtectedEvenIfOldest() {
        val live = listOf(
            tab("visible", 1, protected = true),
            tab("descargando", 2, protected = true),
            tab("a", 3),
            tab("b", 4),
            tab("c", 5)
        )
        assertEquals(listOf("a"), TabSuspensionPolicy.tabsToSuspend(live))
    }

    @Test
    fun protectedOverLimitSuspendsNothingProtected() {
        val live = listOf(
            tab("visible", 1, protected = true),
            tab("cargando", 2, protected = true),
            tab("descargando", 3, protected = true),
            tab("opener", 4, protected = true),
            tab("extra", 5, protected = true)
        )
        assertEquals(emptyList<String>(), TabSuspensionPolicy.tabsToSuspend(live))
    }

    @Test
    fun trimTargetLeavesOnlyVisibleUnderHighPressure() {
        // TRIM_MEMORY_COMPLETE / MODERATE.
        assertEquals(1, TabSuspensionPolicy.targetLiveSessionsForTrimLevel(80))
        assertEquals(1, TabSuspensionPolicy.targetLiveSessionsForTrimLevel(60))
        // BACKGROUND / RUNNING_CRITICAL / RUNNING_LOW.
        assertEquals(2, TabSuspensionPolicy.targetLiveSessionsForTrimLevel(40))
        assertEquals(2, TabSuspensionPolicy.targetLiveSessionsForTrimLevel(15))
        assertEquals(3, TabSuspensionPolicy.targetLiveSessionsForTrimLevel(10))
        // RUNNING_MODERATE y menores: nada.
        assertNull(TabSuspensionPolicy.targetLiveSessionsForTrimLevel(5))
        assertNull(TabSuspensionPolicy.targetLiveSessionsForTrimLevel(0))
    }

    @Test
    fun trimToOneKeepsOnlyProtectedVisible() {
        val live = listOf(
            tab("visible", 50, protected = true),
            tab("a", 10),
            tab("b", 20),
            tab("c", 30)
        )
        val target = TabSuspensionPolicy.targetLiveSessionsForTrimLevel(80)!!
        assertEquals(
            listOf("a", "b", "c"),
            TabSuspensionPolicy.tabsToSuspend(live, maxLive = target)
        )
    }
}
