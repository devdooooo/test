package com.devdooooo.hunt

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class BuyRulesTest {
    @Test fun emptyTeleportNeedsTwoFreshFrames() {
        val track = EmptyTeleport()
        check(!track.feed(1, true))
        check(!track.feed(1, true))
        check(!track.feed(2, false))
        check(!track.feed(3, true))
        check(track.feed(4, true))
    }

    @Test fun savedFourThenTenfoldThenNinety() {
        val tried = mutableSetOf<Int>()
        val modes = mutableListOf<Int>()
        var saved = 4
        var tenfold = false
        for (got in listOf(0, 830, 90)) {
            val mode = qtyOrder(saved, 83, tenfold = tenfold, tried = tried).first()
            modes += mode
            val target = requireNotNull(qtyTarget(83, mode))
            if (qtyAccepted(target, got, null, false)) {
                assertEquals(90, target)
                break
            }
            tried += mode
            if (qtyTenfold(mode, target, got)) {
                saved = 2
                tenfold = true
            }
        }
        assertEquals(listOf(4, 1, 2), modes)
        assertEquals(2, saved)
    }

    @Test fun onlyExactTenfoldOfDigitsConfirmsCursor() {
        assertTrue(qtyTenfold(1, 83, 830))
        assertTrue(qtyTenfold(1, 3, 30))
        assertFalse(qtyTenfold(1, 83, 829))
        assertFalse(qtyTenfold(1, 83, 831))
        assertFalse(qtyTenfold(1, 83, null))
        assertFalse(qtyTenfold(1, 0, 0))
        assertFalse(qtyTenfold(1, 100, 999))
        assertFalse(qtyTenfold(1, Int.MAX_VALUE, -10))
        for (mode in listOf(0, 2, 3, 4)) {
            assertFalse(qtyTenfold(mode, 83, 830))
        }
    }

    @Test fun orderAndCursorEvidence() {
        assertEquals(listOf(4, 1, 0, 3), qtyOrder(4, 83))
        assertEquals(listOf(1, 0, 3, 4), qtyOrder(1, 83))
        assertEquals(listOf(0, 1, 3, 4), qtyOrder(0, 83))
        assertEquals(listOf(1, 0, 3, 4), qtyOrder(99, 83))
        assertEquals(listOf(2, 1, 0, 3, 4), qtyOrder(2, 83))
        assertEquals(listOf(1, 2, 0, 3, 4), qtyOrder(1, 80))
        assertEquals(2, qtyOrder(4, 83, tenfold = true).first())
    }

    @Test fun failedTwoNeverRepeats() {
        assertEquals(
            listOf(1, 0, 3, 4),
            qtyOrder(2, 83, tried = setOf(2))
        )
        assertEquals(
            listOf(0, 3),
            qtyOrder(2, 83, tenfold = true, tried = setOf(4, 1, 2))
        )
        assertEquals(
            listOf(0, 3, 4),
            qtyOrder(2, 80, tenfold = true, tried = setOf(1, 2))
        )
    }

    @Test fun biusAndArrowTargets() {
        assertEquals(90, qtyTarget(83, 2))
        assertEquals(10, qtyTarget(3, 2))
        assertEquals(80, qtyTarget(80, 2))
        assertEquals(990, qtyTarget(999, 2))
        assertEquals(990, qtyTarget(991, 2))
        assertEquals(90, qtyTarget(83, 2, max = 90))
        assertEquals(80, qtyTarget(83, 2, max = 89))
        assertEquals(9990, qtyTarget(9999, 2, max = 9999))
        assertNull(qtyTarget(3, 2, max = 9))
        assertFalse(2 in qtyOrder(2, 3, max = 9))
        for (mode in listOf(0, 1, 3, 4)) {
            assertEquals(83, qtyTarget(83, mode))
            assertEquals(999, qtyTarget(999, mode))
        }
    }

    @Test fun marketNeverRoundsUp() {
        assertEquals(80, qtyTarget(83, 2, partial = true))
        assertEquals(10, qtyTarget(19, 2, partial = true))
        assertEquals(10, qtyTarget(10, 2, partial = true))
        assertNull(qtyTarget(9, 2, partial = true))
        assertNull(qtyTarget(1, 2, partial = true))
        assertFalse(2 in qtyOrder(2, 9, partial = true))
        assertFalse(2 in qtyOrder(1, 9, partial = true, tenfold = true))
        assertEquals(1230, qtyTarget(1234, 2, max = 9999, partial = true))
        assertEquals(1234, qtyTarget(1234, 1, max = 9999, partial = true))
    }

    @Test fun roundedTargetStillRequiresConfirmation() {
        val target = requireNotNull(qtyTarget(83, 2))
        assertFalse(qtyAccepted(target, 83, null, false))
        assertFalse(qtyAccepted(target, 830, null, false))
        assertFalse(qtyAccepted(target, 0, null, false))
        assertFalse(qtyAccepted(target, null, null, false))
        assertTrue(qtyAccepted(target, 90, null, false))
        val q = QuickQty(40, target)
        assertFalse(q.feed(0, 3320, 83))
        assertFalse(q.feed(200, 3600, 83))
        assertFalse(q.feed(400, 3600, 90))
        assertTrue(q.feed(600, 3600, 90))
        assertFalse(qtyAccepted(80, 79, null, true))
        assertTrue(qtyAccepted(80, 79, 79, true))
        assertFalse(qtyAccepted(80, 81, 81, true))
    }

    private fun normal() = Reading(
        zone = Zone.NORMAL,
        mp = 100,
        hp = 100,
        ats = false,
        atsTime = false,
        at = 0L,
        zoneSeen = true
    )

    @Test fun normalRestartsAfterPurchase() = runBlocking {
        var t = 0L
        val stay = NormalStay()
        val stray = StrayNormal()
        var resets = 0
        val guard = BuyNormalGuard({ t }) {
            stay.reset()
            stray.reset()
            resets++
        }
        fun feed(): Boolean {
            if (guard.active()) return false
            return stay.feed(normal(), t)
        }
        assertFalse(feed())
        t = 2900
        guard.during {
            guard.begin()
            t = 7000
            assertFalse(feed())
            t = 12000
            assertFalse(feed())
        }
        assertFalse(guard.active())
        assertEquals(2, resets)
        assertFalse(feed())
        t = 14999
        assertFalse(feed())
        t = 15000
        assertTrue(feed())
    }

    @Test fun thirtySecondsCannotBeExtended() = runBlocking {
        var t = 100L
        val guard = BuyNormalGuard({ t }) {}
        guard.during {
            guard.begin()
            assertTrue(guard.active())
            t = 30_099L
            assertTrue(guard.active())
            guard.begin()
            t = 30_100L
            assertFalse(guard.active())
            guard.begin()
            assertFalse(guard.active())
        }
        assertFalse(guard.active())
        guard.during {
            guard.begin()
            assertTrue(guard.active())
        }
        assertFalse(guard.active())
    }

    @Test fun exceptionAndCancellationReleaseGuard() = runBlocking {
        var resets = 0
        val guard = BuyNormalGuard({ 0L }) { resets++ }
        for (error in listOf(IllegalStateException("시험"), CancellationException("취소"))) {
            val caught = runCatching {
                guard.during {
                    guard.begin()
                    assertTrue(guard.active())
                    throw error
                }
            }.exceptionOrNull()
            assertTrue(caught === error)
            assertFalse(guard.active())
        }
        assertEquals(4, resets)
    }

    @Test fun townCombatStillRunsDuringPurchase() = runBlocking {
        var t = 0L
        val guard = BuyNormalGuard({ t }) {}
        val town = TownFight()
        val reading = Reading(
            zone = Zone.COMBAT,
            mp = 100,
            hp = 100,
            ats = false,
            atsTime = false,
            at = 0L,
            zoneSeen = true,
            place = Place.HEINE,
            townCombat = true
        )
        guard.during {
            guard.begin()
            assertTrue(guard.active())
            assertTrue(townFight(reading))
            assertFalse(town.feed(reading, t))
            t = 1000L
            assertTrue(guard.active())
            assertTrue(town.feed(reading, t))
        }
    }

    @Test fun failuresAreSeparateForEachItem() {
        val f = BiusFailures()
        assertNull(f.failed("순간이동 주문서"))
        assertNull(f.failed("귀환 주문서"))
        assertNull(f.failed("순간이동 주문서"))
        assertNull(f.failed("귀환 주문서"))
        assertEquals(
            "순간이동 주문서를 3번 연속 못 샀어요. 직접 사 두고 다시 시작해 주세요",
            f.failed("순간이동 주문서")
        )
        f.success("귀환 주문서")
        assertNull(f.failed("귀환 주문서"))
        assertNull(f.failed("귀환 주문서"))
        assertTrue(requireNotNull(f.failed("귀환 주문서")).contains("귀환 주문서"))
    }
}
