package com.devdooooo.hunt

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrayNormalTest {
    private fun reading(at: Long) = Reading(
        zone = Zone.NORMAL,
        mp = 100,
        hp = 100,
        ats = false,
        at = at,
        otherPlace = true
    )

    private fun known(at: Long = 0L) = reading(at).copy(
        place = Place.WALL,
        otherPlace = false
    )

    private fun ready(): StrayNormal = StrayNormal().apply {
        assertFalse(feed(known(), 0L))
    }

    @Test
    fun needsKnownPlaceInThisRun() {
        val rule = StrayNormal()
        for (t in 0L..3000L step 300L) {
            assertFalse(rule.feed(reading(t), t))
        }
        assertFalse(rule.feed(known(3100L), 3100L))
        assertFalse(rule.feed(reading(3200L), 3200L))
        assertFalse(rule.feed(reading(3500L), 3500L))
        assertTrue(rule.feed(reading(3800L), 3800L))
    }

    @Test
    fun needsThreeDifferentFramesAndSixHundredMs() {
        val rule = ready()
        assertFalse(rule.feed(reading(100L), 100L))
        assertFalse(rule.feed(reading(400L), 400L))
        assertFalse(rule.feed(reading(400L), 700L))
        assertTrue(rule.feed(reading(701L), 701L))
        assertTrue(rule.feed(reading(701L), 702L))

        rule.reset()
        assertFalse(rule.feed(reading(1000L), 1000L))
        assertFalse(rule.feed(reading(1300L), 1300L))
        assertFalse(rule.feed(reading(1599L), 1599L))
        assertFalse(rule.feed(reading(1599L), 1600L))
        assertTrue(rule.feed(reading(1601L), 1601L))
    }

    @Test
    fun acceptsExactBoundary() {
        val rule = ready()
        assertFalse(rule.feed(reading(100L), 100L))
        assertFalse(rule.feed(reading(400L), 400L))
        assertTrue(rule.feed(reading(700L), 700L))
    }

    @Test
    fun unseenZoneKeepsCount() {
        val rule = ready()
        assertFalse(rule.feed(reading(100L), 100L))
        assertFalse(rule.feed(reading(400L), 400L))
        assertFalse(rule.feed(reading(700L).copy(
            zone = Zone.SAFE, zoneSeen = false, otherPlace = false
        ), 700L))
        assertTrue(rule.feed(reading(800L), 800L))
    }

    @Test
    fun brokenConditionRestartsCount() {
        val r = reading(500L)
        val breaks = listOf(
            null,
            r.copy(zone = Zone.SAFE),
            r.copy(zone = Zone.COMBAT),
            r.copy(otherPlace = false),
            r.copy(ats = true, atsTime = true),
            known(500L)
        )
        for (broken in breaks) {
            val rule = ready()
            assertFalse(rule.feed(reading(100L), 100L))
            assertFalse(rule.feed(reading(400L), 400L))
            assertFalse(rule.feed(broken, 500L))
            assertFalse(rule.feed(reading(700L), 700L))
            assertFalse(rule.feed(reading(1000L), 1000L))
            assertTrue(rule.feed(reading(1300L), 1300L))
        }
    }

    @Test
    fun atsNeedsBothSignsToExclude() {
        for ((ats, time) in listOf(true to false, false to true)) {
            val rule = ready()
            fun frame(t: Long) = reading(t).copy(ats = ats, atsTime = time)
            assertFalse(rule.feed(frame(100L), 100L))
            assertFalse(rule.feed(frame(400L), 400L))
            assertTrue(rule.feed(frame(700L), 700L))
        }
    }

    @Test
    fun knownPlaceExpiresAfterThirtyMinutes() {
        val rule = ready()
        assertFalse(rule.feed(reading(1_799_400L), 1_799_400L))
        assertFalse(rule.feed(reading(1_799_700L), 1_799_700L))
        assertTrue(rule.feed(reading(1_800_000L), 1_800_000L))
        assertFalse(rule.feed(reading(1_800_001L), 1_800_001L))
        assertFalse(rule.feed(reading(1_800_700L), 1_800_700L))
    }

    @Test
    fun townRenewsKnownTime() {
        val rule = StrayNormal()
        val town = Place.values().first { it.town }
        val t = 2_000_000L
        assertFalse(rule.feed(known(t).copy(place = town, zone = Zone.SAFE), t))
        assertFalse(rule.feed(reading(t + 100), t + 100))
        assertFalse(rule.feed(reading(t + 400), t + 400))
        assertTrue(rule.feed(reading(t + 700), t + 700))
    }

    @Test
    fun resetKeepsKnownButStartClearsIt() {
        val rule = ready()
        assertFalse(rule.feed(reading(100L), 100L))
        assertFalse(rule.feed(reading(400L), 400L))
        rule.reset()
        assertFalse(rule.feed(reading(700L), 700L))
        assertFalse(rule.feed(reading(1000L), 1000L))
        assertTrue(rule.feed(reading(1300L), 1300L))

        rule.start()
        assertFalse(rule.feed(reading(1400L), 1400L))
        assertFalse(rule.feed(reading(1700L), 1700L))
        assertFalse(rule.feed(reading(2000L), 2000L))
    }

    @Test
    fun normalStayStillNeedsThreeSeconds() {
        val rule = NormalStay()
        assertFalse(rule.feed(reading(100L), 100L))
        assertFalse(rule.feed(reading(3099L), 3099L))
        assertTrue(rule.feed(reading(3100L), 3100L))
    }

    private fun resource(name: String): ByteArray {
        javaClass.classLoader?.getResourceAsStream(name)?.use {
            return it.readBytes()
        }
        val paths = listOf(
            "../common/src/test/resources",
            "../common/src/main/assets",
            "src/test/resources",
            "src/main/assets",
            "common/src/test/resources",
            "common/src/main/assets"
        )
        return paths.map { File(it, name) }
            .firstOrNull { it.isFile }
            ?.readBytes() ?: error("시험 자료 없음: $name")
    }

    @Test
    fun placePicturesAreNotOtherNames() {
        val reader = PlaceReader(PixelFont.pgm(resource("place.pgm")))
        val bytes = resource("place.ppm")
        var pos = 0

        fun token(): String {
            while (pos < bytes.size) {
                val c = bytes[pos].toInt() and 0xff
                if (c == 35) {
                    while (pos < bytes.size && bytes[pos].toInt() != 10) pos++
                } else if (c <= 32) {
                    pos++
                } else break
            }
            val start = pos
            while (pos < bytes.size && (bytes[pos].toInt() and 0xff) > 32) pos++
            require(pos > start) { "PPM 머리말 오류" }
            return String(bytes, start, pos - start, Charsets.US_ASCII)
        }

        require(token() == "P6")
        val width = token().toInt()
        val height = token().toInt()
        require(token() == "255")
        require(pos < bytes.size && (bytes[pos].toInt() and 0xff) <= 32)
        if (bytes[pos].toInt() == 13 && bytes.getOrNull(pos + 1)?.toInt() == 10) {
            pos++
        }
        pos++
        require(bytes.size - pos == width * height * 3)

        val w = PlaceReader.W
        val h = PlaceReader.H
        require(width > 0 && height > 0 && width % w == 0 && height % h == 0) {
            "이름 그림 크기 확인 필요: ${width}×${height}"
        }

        var index = 0
        for (y0 in 0 until height step h) {
            for (x0 in 0 until width step w) {
                val px = IntArray(w * h) { i ->
                    val o = pos + ((y0 + i / w) * width + x0 + i % w) * 3
                    ((bytes[o].toInt() and 0xff) shl 16) or
                        ((bytes[o + 1].toInt() and 0xff) shl 8) or
                        (bytes[o + 2].toInt() and 0xff)
                }
                val found = reader.read(px)
                assertFalse("그림 ${index}번: $found", reader.other)
                index++
            }
        }
        assertTrue(index > 0)
        reader.read(IntArray(w * h))
        assertFalse(reader.other)
    }
}
