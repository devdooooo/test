package com.devdooooo.hunt

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Test

class MeatTest {
    private class Bag : MeatBag() {
        var left = 19
        var stuck = false
        var old = false
        var swap = false
        var stop = false
        var other = false
        var checks = 0
        var eaten = 0
        var rows = 0
        override suspend fun frame() = true
        override suspend fun icons() = if (left > 0 && rows == 0) listOf(Hit(10f, 10f, 0.95)) else emptyList()
        var stays = false
        override suspend fun gone(hit: Hit) = !old && !(stays && checks > 0)
        override suspend fun tip(hit: Hit) =
            if (stays && checks > 0) MeatTip.Match(left) else MeatTip.None
        override suspend fun scroll() = --rows >= 0
        override fun safe() = true
        override suspend fun inspect(hit: Hit): MeatTip {
            checks++
            if (stop) throw CancellationException()
            if (other) return MeatTip.Other
            val tip = MeatTip.Match(left)
            if (swap) left = 0
            return tip
        }
        override suspend fun eat(hit: Hit, count: Int) {
            check(count == left && ++eaten == checks)
            if (!stuck) left--
        }
        fun play() = runBlocking { run(Bites()) }
    }

    @Test fun off() = check(!Meals().enabled(false))
    @Test fun full() = check(!hungry(100, 100))
    @Test fun hungryTwice() = check(hungry(99, 99))
    @Test fun uncertain() = check(!hungry(null, null) && !hungry(99, 98))

    @Test fun digitsAndBar() {
        val bytes = File("../common/src/main/assets/pixelfont.pgm").readBytes()
        val font = PixelFont.load(bytes)
        val glyphs = PixelFont.pgm(bytes)
        val g = PixelFont.Gray(68, 28, FloatArray(68 * 28))
        for ((i, c) in "%99".withIndex()) for (j in 0 until 16) for (x in 0 until 11) {
            g.v[(6 + j) * g.w + 52 - Math.round(i * PixelFont.PITCH) + x] =
                glyphs.v[j * glyphs.w + PixelFont.ORDER.indexOf(c) * 11 + x]
        }
        check(font.hunger(g, 100) == 99)
        check(font.hunger(g, 50) == null)
    }

    @Test fun nineteen() {
        val b = Bag().apply { rows = 3 }
        check(b.play() == null && b.checks == 19 && b.eaten == 19)
    }

    /** 이름표가 사라지지 않는 화면에서도 개수가 줄면 이어서 먹는다 */
    @Test fun tipStays() {
        val b = Bag().apply { stays = true }
        check(b.play() == null && b.eaten == 19)
        val c = Bag().apply { stays = true; stuck = true }
        check(c.play() != null && c.eaten == 1)
    }

    @Test fun cap() {
        val b = Bag().apply { left = 27 }
        check(b.play() != null && b.eaten == 19)
    }

    @Test fun replaced() {
        val b = Bag().apply { swap = true }
        check(b.play() != null && b.eaten == 0)
    }

    @Test fun wrongName() {
        val b = Bag().apply { other = true }
        check(b.play() != null && b.eaten == 0)
    }

    @Test fun lingering() {
        val b = Bag().apply { old = true }
        check(b.play() != null && b.checks == 0 && b.eaten == 0)
    }

    @Test fun unchanged() {
        val b = Bag().apply { stuck = true }
        check(b.play() != null && b.eaten == 2)
    }

    @Test(expected = CancellationException::class)
    fun cancel() { Bag().apply { stop = true }.play() }

    @Test fun failuresAndRestart() {
        val m = Meals()
        m.fail()
        check(m.enabled(true))
        m.fail()
        check(!m.enabled(true) && Meals().enabled(true))
    }

    @Test fun samePercent() {
        val m = Meals()
        m.finish(99, 99, true)
        check(!m.enabled(true))
    }

    @Test fun noFrameKept() {
        val vision = File("../turnhunt/src/main/java/com/devdooooo/hunt/Vision.kt").readText()
            .substringAfter("fun timeOverLines").substringBefore("internal fun atsFrame")
        check("bitmapPiece" in vision && "part.releasing" in vision)
        check(vision.lines().filter { "Mat()" in it }.all { ".releasing" in it })
        check("createBitmap" !in vision && "clone()" !in vision)
    }
}
