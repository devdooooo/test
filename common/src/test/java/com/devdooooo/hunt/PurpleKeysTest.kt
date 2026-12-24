package com.devdooooo.hunt

import com.devdooooo.hunt.PurpleKeys.Box
import com.devdooooo.hunt.PurpleKeys.Btn
import com.devdooooo.hunt.PurpleKeys.Mode
import com.devdooooo.hunt.PurpleKeys.Pos
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.math.abs

/** [퍼플 키 초기화]: 퍼플 편집 화면을 흉내 내서 끝까지 돌려 봄 (버튼 이름·배치는 12/24 태블릿에서 읽은 것) */
class PurpleKeysTest {
    private val defaults = listOf("게임종료", "ESC", "설정", "캐릭터정보", "ATS", "마법", "UI전환", "인벤토리", "줍기")

    private class Fake(val w: Int, val h: Int, val size: Int, names: List<Pair<String, Pos>>, val icon: Box? = Box(w - 132, h - 138, w - 36, h - 42)) : PurpleKeys.Ui {
        val bs = names.map { Btn(it.first, at(it.second)) }.toMutableList()
        var mode = Mode.GAME; var picked = ""; var saved = false; var deleted = 0; var menuButtons = 3
        var under = emptySet<String>(); var badKey: String? = null; var stuck = false; var drags = 0; var lostPress = 0
        fun at(p: Pos) = Box((p.x - size / 2f).toInt(), (p.y - size / 2f).toInt(), (p.x - size / 2f).toInt() + size, (p.y - size / 2f).toInt() + size)
        val panel = listOf(Box(w / 2 - 152, h * 6 / 10, w / 2 - 8, h * 6 / 10 + 72), Box(w / 2 + 20, h * 6 / 10, w / 2 + 164, h * 6 / 10 + 72), Box(w / 2 - 77, h - 112, w / 2 + 77, h - 40))
        val menu = (0 until 3).map { Box(w - 336 + it * 112, 16, w - 240 + it * 112, 112) }
        override suspend fun read() = PurpleKeys.View(mode, w, h, if (mode == Mode.MENU) emptyList() else bs.toList(), icon.takeIf { mode == Mode.GAME }, Box(0, 0, 128, 80),
            if (mode == Mode.EDIT) panel else emptyList(), if (mode == Mode.MENU) menu.take(menuButtons) else emptyList(), picked, size.toFloat())
        override suspend fun click(id: String): Boolean {
            when (id) {
                PurpleKeys.ADD -> if (mode == Mode.EDIT) { mode = Mode.PICK; picked = "" }
                PurpleKeys.SAVE -> if (mode == Mode.EDIT) { mode = Mode.GAME; saved = true }
                PurpleKeys.PICK_CANCEL -> if (mode == Mode.PICK) mode = Mode.EDIT
                PurpleKeys.PICK_OK -> if (mode == Mode.PICK && picked != "") { bs += Btn(picked, at(Pos(w / 2f, h * 0.28f))); mode = Mode.EDIT }
            }
            return true
        }
        override suspend fun key(name: String): Boolean {
            if (name == badKey) return false
            if (lostPress > 0) { lostPress--; return true }
            picked = if (picked == "") name else "$picked+$name"; return true
        }
        override suspend fun tap(x: Float, y: Float) {
            if (mode == Mode.GAME && icon!!.has(x, y)) mode = Mode.MENU
            else if (mode == Mode.MENU && menu[0].has(x, y)) mode = Mode.EDIT
        }
        override suspend fun drag(from: Pos, to: Pos) {
            check(mode == Mode.EDIT); drags++
            val i = bs.indices.filter { bs[it].box.has(from.x, from.y) }.let { l -> l.lastOrNull { bs[it].name !in under } ?: l.lastOrNull() ?: -1 }
            check(i >= 0) { "빈 곳을 끔 $from" }
            val b = bs[i].box
            check(!(from.x > b.r - size * 0.385f && from.y < b.t + size * 0.385f)) { "✕ 를 누름" }
            if (stuck) return
            val dx = (to.x - from.x).toInt().coerceIn(-b.l, w - b.r); val dy = (to.y - from.y).toInt().coerceIn(-b.t, h - b.b)
            bs[i] = Btn(bs[i].name, Box(b.l + dx, b.t + dy, b.r + dx, b.b + dy))
        }
        override suspend fun pause(ms: Long) { kotlinx.coroutines.yield(); if (stopAt in 1..drags) { stopAt = 0; stop() } }
        var stopAt = 0; var stop: () -> Unit = {}
        override fun progress(done: Int, total: Int) { check(done in 0..total) { "$done / $total" } }
    }

    /** 폰(20:9) · 태블릿 · 폴드 바깥 화면 */
    private val screens = listOf(Triple(2340, 1080, 156), Triple(2800, 1752, 104), Triple(2316, 904, 130), Triple(3120, 1440, 182))
    private fun rnd(f: Fake) = java.util.Random(7).let { r -> { Pos(f.w * (0.2f + 0.7f * r.nextFloat()), f.h * (0.1f + 0.8f * r.nextFloat())) } }

    private fun verify(f: Fake) {
        val gx = Layout.of(f.w, f.h).gx
        for (n in PurpleKeys.USED) f.bs.last { it.name == n }.box.let { check(it.cx > f.w - gx && it.r <= f.w + 2 && it.b <= f.h + 2) { "${f.w}x${f.h} $n $it" } }
        for (b in f.bs) if (b.name !in PurpleKeys.USED) check(b.box.cx < gx) { "${f.w}x${f.h} ${b.name} ${b.box}" }
        // 보이는 부분끼리 겹치지 않고 퍼플 아이콘도 가리지 않음
        for (i in f.bs.indices) {
            for (j in 0 until i) { val a = f.bs[i].box; val b = f.bs[j].box; check(maxOf(abs(a.cx - b.cx), abs(a.cy - b.cy)) >= f.size * 0.84f) { "${f.w}x${f.h} 겹침 ${f.bs[i]} ${f.bs[j]}" } }
            check(!f.icon!!.hits(f.bs[i].box.cx, f.bs[i].box.cy, f.size * 0.42f)) { "아이콘 가림 ${f.bs[i]}" }
        }
        check(f.saved && f.mode == Mode.GAME)
    }

    @Test fun fromDefaults() = runBlocking {
        for ((w, h, s) in screens) {
            val f = Fake(w, h, s, emptyList()); val r = rnd(f)
            defaults.forEach { f.bs += Btn(it, f.at(r())) }
            val d = PurpleKeys.Job(f).run()
            verify(f); check(d.failed.isEmpty() && f.bs.size == defaults.size + 14 && PurpleKeys.ready(d.view))
            println("${w}x$h: 끌기 ${f.drags}번")
        }
    }

    /** 직접 만든 버튼(Ctrl+G)·같은 키 두 개·완전히 겹친 버튼이 있어도 하나도 안 지움. 두 번째에는 옮길 것이 없음 */
    @Test fun keepsUserButtonsAndRepeats() = runBlocking {
        for ((w, h, s) in screens) {
            val same = Pos(w * 0.5f, h * 0.3f)
            val f = Fake(w, h, s, (defaults + PurpleKeys.USED.filter { it != "ESC" && it != "ATS" && it != "F4" } + listOf("CTRL+G", "F5", "")).map { it to same })
            val n = f.bs.size
            PurpleKeys.Job(f).run(); verify0(f, n + 1)
            f.drags = 0; f.saved = false
            PurpleKeys.Job(f).run(); check(f.drags == 0 && f.saved && f.bs.size == n + 1)
        }
    }
    private fun verify0(f: Fake, n: Int) { check(f.bs.size == n && f.bs.any { it.name == "CTRL+G" }); val gx = Layout.of(f.w, f.h).gx
        for (k in PurpleKeys.USED) check(f.bs.any { it.name == k && it.box.cx > f.w - gx }) { k }
        check(f.bs.count { it.name == "F5" && it.box.cx < gx } == 1) }

    /** 자리가 서로 바뀐 두 버튼 */
    @Test fun swapsTwo() = runBlocking {
        val f = Fake(2800, 1752, 104, emptyList()); defaults.forEach { f.bs += Btn(it, f.at(Pos(600f, 600f))) }
        PurpleKeys.Job(f).run()
        val a = f.bs.indexOfFirst { it.name == "F5" }; val b = f.bs.indexOfFirst { it.name == "F9" }
        val t = f.bs[a].box; f.bs[a] = Btn("F5", f.bs[b].box); f.bs[b] = Btn("F9", t)
        PurpleKeys.Job(f).run(); verify(f)
    }

    /** 옮길 버튼이 이미 제자리인 버튼에 거의 가려짐. 보이는 순서가 읽은 순서와 같을 때도, 다를 때도 (12/24 태블릿) */
    @Test fun coveredByPlaced() = runBlocking {
        for (under in listOf(emptySet(), setOf("F5"))) for ((dx, dy) in listOf(-11f to 2f, 0f to 0f, 9f to -8f)) {
            val f = Fake(2800, 1752, 104, defaults.map { it to Pos(900f, 500f) }); PurpleKeys.Job(f).run()
            f.bs.first { it.name == "F5" }.box.let { b -> f.bs[f.bs.indexOfFirst { it.name == "설정" }] = Btn("설정", f.at(Pos(b.cx + dx, b.cy + dy))) }
            f.under = under; f.drags = 0
            PurpleKeys.Job(f).run(); verify(f); check(f.drags <= 4) { "${f.drags}" }
        }
    }

    /** 못 고른 키는 [완료]를 누르지 않고 건너뜀, 누름이 한 번 빠지면 다시 함 */
    @Test fun wrongKeyIsNotAdded() = runBlocking {
        val f = Fake(2800, 1752, 104, defaults.map { it to Pos(900f, 500f) }); f.badKey = "G"; f.lostPress = 1
        val d = PurpleKeys.Job(f).run()
        check(d.failed == listOf("ALT+G") && f.saved && f.bs.none { it.name == "ALT" } && f.bs.count { it.name == "TAB" } == 1)
    }

    /** 볼륨 다운으로 멈춤: 옮긴 데까지 저장하고 편집 화면을 닫음. 다시 하면 이어서 끝냄 */
    @Test fun cancelKeepsButtons() = runBlocking {
        val f = Fake(2800, 1752, 104, defaults.map { it to Pos(900f, 500f) })
        for (at in listOf(3, 14)) {
            val j = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { PurpleKeys.Job(f).run() }
            f.drags = 0; f.saved = false; f.stopAt = at; f.stop = { j.cancel() }
            j.join(); check(j.isCancelled && f.saved && f.mode == Mode.GAME && f.bs.size >= defaults.size) { "$at ${f.mode}" }
        }
        PurpleKeys.Job(f).run(); verify(f); check(f.bs.size == defaults.size + 14)
    }

    /** 옆에 검은 곳이 없는 폴드 안쪽 화면: 위아래 띠로. 로그 자리·인벤토리 Close 자리는 비움 */
    @Test fun foldBands() = runBlocking {
        for ((w, h, s) in listOf(Triple(2176, 1812, 132), Triple(2176, 1812, 137), Triple(2208, 1840, 132), Triple(2184, 1968, 132)))
            for (icon in listOf(Box(w - 156, h - 731, w - 26, h - 601), Box(w - 160, h - 160, w - 30, h - 30), Box(w - 160, 10, w - 30, 140))) {
                val f = Fake(w, h, s, emptyList(), icon); val r = rnd(f)
                (defaults + "F7" + "F8").forEach { f.bs += Btn(it, f.at(r())) }
                val d = PurpleKeys.Job(f).run(); val m = Layout.of(w, h)
                check(d.failed.isEmpty() && f.saved && f.bs.size == defaults.size + 14 && PurpleKeys.ready(d.view))
                for (b in f.bs) {
                    val low = b.box.cy > h - m.gy
                    check(low || b.box.cy < m.gy) { "$w $b" }
                    check(b.box.l >= -2 && b.box.t >= -2 && b.box.r <= w + 2 && b.box.b <= h + 2)
                    if (low) check(b.box.l + s * 0.06f >= s * 246f / 52f - 2) { "로그 자리 $b" }
                    if (icon.b < h - 160) check(low == (b.name in PurpleKeys.USED && b.name[0] == 'F')) { "$b" }
                    if (!low) check(b.box.r <= m.x(1430f) + 2 || b.box.l + s * 0.07f >= m.x(1570f) - 2) { "Close 자리 $b" }
                    check(!icon.hits(b.box.cx, b.box.cy, s * 0.42f)) { "아이콘 $b" }
                }
                for (i in f.bs.indices) for (j in 0 until i) { val a = f.bs[i].box; val b = f.bs[j].box; check(maxOf(abs(a.cx - b.cx), abs(a.cy - b.cy)) >= s * 0.84f) { "겹침 ${f.bs[i]} ${f.bs[j]}" } }
                if (icon.t == h - 731) println("$w x $h/$s: 끌기 ${f.drags} " + f.bs.joinToString(" ") { "${it.name}@${it.box.cx.toInt()},${it.box.cy.toInt()}" })
                f.drags = 0; PurpleKeys.Job(f).run(); check(f.drags == 0)
            }
    }

    @Test fun stopsSafely() = runBlocking {
        fun stop(f: Fake) = runCatching { runBlocking { PurpleKeys.Job(f).run() } }.exceptionOrNull().also { check(it is PurpleKeys.Stop) { "$it" } }!!.message!!
        Fake(2800, 1752, 104, defaults.map { it to Pos(900f, 500f) }).let { it.stuck = true; println(stop(it)); check(it.mode == Mode.GAME) }
        // 메뉴 모양이 다르면 아무 버튼이나 누르지 않음
        Fake(2800, 1752, 104, defaults.map { it to Pos(900f, 500f) }).let { it.menuButtons = 2; println(stop(it)); check(it.drags == 0) }
        // 옆이 좁은 4:3 화면은 시작하지 않음
        Fake(2048, 1536, 104, defaults.map { it to Pos(900f, 500f) }).let { println(stop(it)); check(it.drags == 0) }
    }
}
