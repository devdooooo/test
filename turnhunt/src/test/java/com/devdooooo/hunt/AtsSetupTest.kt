package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AtsSetupTest {
    private class Fake(val fail: Boolean = false) : AtsPort {
        var opened = false
        var buff = true
        var high = false
        var menu = false
        var time = false
        var one = false
        var saved = 0
        var cleared = 0
        val cells = listOf(CharArray(18) { 'X' }, CharArray(16) { 'X' })
        val active get() = cells[if (buff) 0 else 1]
        override suspend fun read(): AtsReader.View {
            if (!opened) return AtsReader.View(setOf("settings", "off"), "")
            val flags = mutableSetOf("book", "save")
            flags += if (buff) listOf("buff", "items") else listOf("combat", "condition")
            flags += if (high) listOf("haste") else listOf("first", "turn", "shield", "armor")
            if (menu) flags += "menu"
            if (time) flags += "time"
            if (one) flags += "one"
            return AtsReader.View(flags, String(active))
        }
        override suspend fun tap(x: Int, y: Int, twice: Boolean) {
            if (!opened) {
                assertEquals(1200 to 355, x to y)
                assertTrue(twice)
                opened = true
                return
            }
            if (twice) {
                val i = (if (buff) AtsReader.buffs else AtsReader.slots).indexOf(x to y)
                if (buff) assertTrue(y >= 426)
                active[i] = '-'
                cleared++
            } else when (x to y) {
                1065 to 89 -> high = false
                1065 to 225 -> high = true
                418 to 625 -> saved++
                160 to 27 -> buff = false
                203 to 315 -> menu = true
                115 to 449 -> { menu = false; time = true }
                134 to 348 -> assertTrue(time)
                else -> error("허용하지 않은 클릭")
            }
        }
        override suspend fun drag(x: Int, y: Int, to: Pair<Int, Int>) {
            if (!buff) assertEquals(1214 to 353, x to y)
            if (fail) return
            val i = (if (buff) AtsReader.buffs else AtsReader.slots).indexOf(to)
            active[i] = if (buff) "SAH"[i] else 'T'
        }
        override suspend fun number() { one = true }
    }

    @Test fun savesOnlyRequestedCells() = runBlocking {
        val fake = Fake()
        AtsSetup(fake) {}.run()
        assertEquals(34, fake.cleared)
        assertEquals("SAH" + "-".repeat(15), String(fake.cells[0]))
        assertEquals("TTTTTTTTT-------", String(fake.cells[1]))
        assertTrue(fake.one)
        assertEquals(2, fake.saved)
    }

    @Test fun failedDragStopsBeforeSave() = runBlocking {
        val fake = Fake(true)
        assertTrue(runCatching { AtsSetup(fake) {}.run() }.isFailure)
        assertEquals(0, fake.saved)
    }

    @Test fun unknownScreenIsNotASkillPanel() {
        val empty = AtsReader.read(ByteArray(1440 * 1080))
        assertFalse(empty.combat())
        assertFalse(empty.buff())
        assertTrue(empty.flags.isEmpty())
    }
}
