package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** 지역 이름 읽기와 도착 판단 (폰 없이). 그림은 퍼플 녹화·캡처에서 이름 자리만 자른 것 */
class PlaceTest {
    private fun file(p: String) = listOf(File("../common/src/$p"), File("common/src/$p")).first { it.exists() }
    private val reader = PlaceReader(PixelFont.pgm(file("main/assets/place.pgm").readBytes()))
    private val one = PlaceReader.W * PlaceReader.H
    private fun images(f: File): List<IntArray> {
        val raw = f.readBytes(); val n = raw.size / (one * 3); val off = raw.size - n * one * 3
        return (0 until n).map { i -> IntArray(one) { k -> val o = off + (i * one + k) * 3; (0..2).fold(0) { a, c -> (a shl 8) or (raw[o + c].toInt() and 0xff) } } }
    }
    private fun show(f: PlaceReader.Found?) = f?.let { "${it.place} ${it.zone}" } ?: "- -"

    /** 마을 7곳, 오렌 설벽, 여관방, 사냥터 + 이름이 없는 화면. 눈밭·밤·캐릭터가 가린 것, 전투존이라 빨간 마을 이름 포함 */
    @Test fun namesFromRecordings() =
        assertEquals(file("test/resources/place.txt").readLines().filter { it.isNotBlank() }, images(file("test/resources/place.ppm")).map { show(reader.read(it)) })

    /** 폰(3120×1440)·태블릿(2800×1752) 화면 크기에서도 같은 자리를 기준 크기로 가져오는지 */
    @Test fun otherScreenSizes() {
        val want = file("test/resources/place.txt").readLines().filter { it.isNotBlank() }
        for ((w, h) in listOf(2340 to 1080, 3120 to 1440, 2800 to 1752)) {
            val lm = Layout.of(w, h)
            images(file("test/resources/place.ppm")).forEachIndexed { i, im ->
                if (i % 3 != 1) return@forEachIndexed   // 이름마다 보통 화면 하나씩
                // 기준 화면의 점을 실제 화면 크기로 늘려 그린 것처럼 (사이는 부드럽게)
                val got = reader.read(PlaceReader.crop(w, h) { x, y ->
                    val fx = (lm.cx(x + 0.5f) - PlaceReader.X - 0.5f).coerceIn(0f, PlaceReader.W - 1.001f); val fy = (lm.cy(y + 0.5f) - PlaceReader.Y - 0.5f).coerceIn(0f, PlaceReader.H - 1.001f)
                    val a = fx.toInt(); val b = fy.toInt(); val u = fx - a; val v = fy - b
                    fun c(s: Int): Int { fun q(xx: Int, yy: Int) = (im[yy * PlaceReader.W + xx] shr s and 0xff).toFloat()
                        return ((q(a, b) * (1 - u) + q(a + 1, b) * u) * (1 - v) + (q(a, b + 1) * (1 - u) + q(a + 1, b + 1) * u) * v + 0.5f).toInt() }
                    (c(16) shl 16) or (c(8) shl 8) or c(0)
                })
                assertEquals("${w}x$h #$i", want[i], show(got))
            }
        }
    }

    private fun found(p: Place, z: Zone?) = PlaceReader.Found(p, z, 1f)

    /** 마을 안 컴뱃존은 사냥터로 보지 않음. 이름이 잠깐 가려져도 그대로 */
    @Test fun combatInsideTownIsNotHunting() {
        val m = ZoneMemory()
        assertEquals(ZoneMemory.Result(Zone.SAFE, true), m.feed(Zone.COMBAT, found(Place.TALK, Zone.COMBAT), 10_000))
        assertEquals(ZoneMemory.Result(Zone.SAFE, true), m.feed(Zone.COMBAT, null, 11_000))
        assertEquals(ZoneMemory.Result(Zone.COMBAT, false), m.feed(Zone.COMBAT, null, 12_500))
        // 사냥터 이름이 보이면 바로 사냥터
        m.feed(Zone.COMBAT, found(Place.TALK, Zone.COMBAT), 20_000)
        assertEquals(ZoneMemory.Result(Zone.COMBAT, false), m.feed(Zone.COMBAT, found(Place.LAND, Zone.COMBAT), 20_250))
    }

    /** 존 글자를 못 읽으면 이름 색으로. 둘 다 못 읽으면 2초 뒤 모름 */
    @Test fun nameColorHelpsZone() {
        val m = ZoneMemory()
        assertEquals(Zone.UNKNOWN, m.feed(null, null, 10_000).zone)
        assertEquals(Zone.SAFE, m.feed(null, found(Place.OREN, Zone.SAFE), 10_250).zone)
        assertEquals(Zone.SAFE, m.feed(Zone.NORMAL, found(Place.OREN, Zone.SAFE), 10_500).zone)
        assertEquals(Zone.NORMAL, m.feed(null, found(Place.WALL, Zone.NORMAL), 10_750).zone)
        assertEquals(Zone.COMBAT, m.feed(null, found(Place.SHADOW, Zone.COMBAT), 11_000).zone)
        assertEquals(Zone.COMBAT, m.feed(null, null, 12_900).zone)
        assertEquals(Zone.UNKNOWN, m.feed(null, null, 13_100).zone)
    }

    private fun at(p: Place?, z: Zone = Zone.SAFE) = Reading(z, 50, 80, false, at = 0, place = p)

    @Test fun arrivalByName() {
        val a = Arrival(Place.TRIA, Place.OREN)
        // 아직 오렌: 안전존이어도 도착이 아님 (예전엔 여기서 도착으로 봤음)
        for (t in 0L..5000L step 250) assertNull(a.feed(at(Place.OREN), t))
        assertNull(a.feed(at(Place.TRIA), 5250))
        assertEquals(Arrival.How.NAME, a.feed(at(Place.TRIA), 5650))
    }
    @Test fun arrivalWithoutNameFallsBackToZone() {
        val a = Arrival(Place.TRIA, null)
        assertNull(a.feed(at(null), 0)); assertNull(a.feed(at(null), 2400))
        assertEquals(Arrival.How.ZONE, a.feed(at(null), 2500))
        val b = Arrival(Place.TRIA, null)
        for (t in 0L..9000L step 250) assertNull(b.feed(at(null, Zone.COMBAT), t))
    }
    @Test fun arrivalInTheSameTown() {
        val a = Arrival(Place.OREN, Place.OREN)
        assertNull(a.feed(at(Place.OREN), 0))
        assertEquals(Arrival.How.ZONE, a.feed(at(Place.OREN), 400))
    }
}
