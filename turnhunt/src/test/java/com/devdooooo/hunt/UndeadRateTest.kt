package com.devdooooo.hunt

import android.content.Context
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** 턴 언데드 판정 · 리포트 저장과 표시 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UndeadRateTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val start = Report.Exp(56, 45.2323)
    private val raised = Report.Exp(56, 45.2373)

    private fun attempt(glow: Int? = 0, exp: Report.Exp? = start, mp: Int = 80) =
        UndeadRate().apply { tap(0L, 900f, 500f, mp, exp, glow) }

    private fun UndeadRate.result(hit: Int = 0, miss: Int = 0, up: Int = 0, same: Int = 0, tries: Int = 1) {
        val expected = Report.Undead(3000L, tries, hit, miss, up, same)
        val actual = total(2000L, 3000L)
        check(actual == expected) { "$actual / $expected" }
    }

    @Test fun lightAndExp() {
        val r = attempt()
        check(r.waiting(250L) == (900f to 500f))
        r.look(250L, 80, raised, 150)
        r.look(800L, 76, start, 0)
        r.result(hit = 1, up = 1)
    }

    @Test fun onlyMpDropped() {
        val r = attempt()
        r.look(250L, 80, start, 0)
        r.look(1100L, 76, start, 0)
        r.result(miss = 1, same = 1)
    }

    @Test fun noCast() {
        val r = attempt()
        r.look(800L, 80, start, 0)
        r.look(1000L, 80, raised, 0)
        r.result()
    }

    @Test fun alreadyYellow() {
        val r = attempt(glow = 150)
        r.look(800L, 76, raised, 500)
        r.result(up = 1)
    }

    @Test fun missingFirstGlow() {
        val r = attempt(glow = null)
        r.look(800L, 76, start, 300)
        r.result(same = 1)
    }

    @Test fun lateExp() {
        val r = attempt()
        r.look(250L, 76, start, 200)
        r.look(1201L, 76, raised, 0)
        r.result(hit = 1)
    }

    @Test fun unchangedBeforeLateExp() {
        val r = attempt()
        r.look(600L, 76, start, 0)
        r.look(1300L, 76, raised, 0)
        r.result(miss = 1, same = 1)
    }

    @Test fun unreadableExp() {
        val r = attempt()
        r.look(800L, 76, null, 180)
        r.result(hit = 1)
        val noStart = attempt(exp = null)
        noStart.look(800L, 76, raised, 0)
        noStart.result(miss = 1)
    }

    @Test fun nextTapClosesPrevious() {
        val r = attempt()
        r.look(250L, 76, start, 0)
        r.tap(300L, 1100f, 600f, 76, start, 0)
        check(r.waiting(400L) == (1100f to 600f))
        r.look(550L, 72, raised, 180)
        r.result(hit = 1, up = 1, tries = 2)
    }

    @Test fun levelUp() {
        val r = attempt(exp = Report.Exp(56, 99.9980))
        r.look(700L, 76, Report.Exp(57, 0.0030), 200)
        r.result(hit = 1, up = 1)
    }

    @Test fun emptyTotal() {
        val r = UndeadRate()
        check(r.waiting(0L) == null)
        check(r.total(2000L, 3000L) == null)
    }

    @Test fun tooEarlyForMissOrSame() {
        val r = attempt()
        r.look(599L, 76, start, 0)
        r.close(1000L)
        r.result()
    }

    @Test fun missingMpOrSmallDrop() {
        for (mp in listOf(0, -1, 79)) {
            val r = attempt()
            r.look(800L, mp, raised, 0)
            r.result()
        }
        val r = attempt(mp = 0)
        r.look(800L, 76, start, 0)
        r.result()
    }

    @Test fun lightWithoutMp() {
        val r = attempt()
        r.look(600L, 0, start, 150)
        r.result(hit = 1, same = 1)
    }

    @Test fun expAndLightAreSeparate() {
        val r = attempt()
        r.look(800L, 78, raised, 149)
        r.result(miss = 1, up = 1)
        val noGlow = attempt()
        noGlow.look(800L, 76, raised, null)
        noGlow.result(up = 1)
    }

    @Test fun badExpIsIgnored() {
        val r = attempt()
        r.look(700L, 76, Report.Exp(56, 55.2323), 0)
        r.look(900L, 76, Report.Exp(56, 44.2323), 0)
        r.result(miss = 1)
    }

    @Test fun expLimit() {
        val r = attempt(exp = Report.Exp(56, 40.0))
        r.look(1200L, 76, Report.Exp(56, 45.0), 150)
        r.result(hit = 1, up = 1)
    }

    @Test fun expiredAndClosed() {
        val r = attempt()
        check(r.waiting(1700L) != null)
        check(r.waiting(1701L) == null)
        r.look(1701L, 76, raised, 200)
        r.result()
        val closed = attempt()
        closed.look(700L, 76, start, 0)
        closed.close(800L)
        closed.close(900L)
        check(closed.waiting(1000L) == null)
        closed.look(1000L, 76, raised, 200)
        closed.result(miss = 1, same = 1)
        closed.result(miss = 1, same = 1)
    }

    @Test fun mixedReportLines() {
        Report.clear(ctx)
        try {
            val now = System.currentTimeMillis()
            val a = Report.Turn(now - 1000L, 60000L, 40000L, 0.125, start, raised)
            val b = Report.Turn(now, 70000L, 50000L, 0.25)
            val u = Report.Undead(now, 12, 7, 4, 6, 5)
            Report.add(ctx, a)
            Report.addUndead(ctx, u)
            File(ctx.filesDir, "report.jsonl").appendText("잘못된 줄\n{\"undead\":1}\n")
            Report.add(ctx, b)
            check(Report.all(ctx) == listOf(a, b))
            check(Report.undeads(ctx) == listOf(u))
            val text = Report.summary(ctx)
            check(text.indexOf("■ 턴 언데드") > text.indexOf("■ 시간당"))
            check(text.indexOf("■ 턴 언데드") < text.indexOf("■ 일간"))
            check("오늘  12회 · 성공 64% · 경험치 오름 55%" in text)
        } finally {
            Report.clear(ctx)
        }
    }

    @Test fun onlyUndeadAndClear() {
        Report.clear(ctx)
        try {
            val empty = Report.summary(ctx)
            check("턴 언데드" !in empty)
            val u = Report.Undead(System.currentTimeMillis(), 3, 1, 1, 0, 0)
            Report.addUndead(ctx, u)
            check(Report.all(ctx).isEmpty())
            check(Report.undeads(ctx) == listOf(u))
            val text = Report.summary(ctx)
            check(text.startsWith("$empty\n\n■ 턴 언데드\n"))
            check("오늘  3회 · 성공 50% · 경험치 확인 중" in text)
            check("7일  3회 · 성공 50% · 경험치 확인 중" in text)
            Report.clear(ctx)
            check(Report.all(ctx).isEmpty())
            check(Report.undeads(ctx).isEmpty())
            check(Report.summary(ctx) == empty)
        } finally {
            Report.clear(ctx)
        }
    }

    @Test fun noUndeadInOldReport() {
        Report.clear(ctx)
        try {
            Report.add(ctx, Report.Turn(System.currentTimeMillis(), 60000L, 40000L, 0.125))
            val text = Report.summary(ctx)
            check("턴 언데드" !in text)
            check("■ 일간" in text)
        } finally {
            Report.clear(ctx)
        }
    }

    @Test fun undeadTextPeriodsAndRounding() {
        val old = Report.Undead(99L, 100, 100, 0, 100, 0)
        val yesterday = Report.Undead(100L, 4, 0, 0, 1, 2)
        val today = Report.Undead(200L, 8, 5, 3, 2, 1)
        check(Report.undeadText(listOf(old), 200L, 100L) == "")
        check(Report.undeadText(listOf(Report.Undead(200L, 0, 0, 0, 0, 0)), 200L, 100L) == "")
        val week = Report.undeadText(listOf(old, yesterday), 200L, 100L)
        check("오늘" !in week)
        check("7일  4회 · 성공 확인 중 · 경험치 오름 33%" in week)
        val text = Report.undeadText(listOf(old, yesterday, today), 200L, 100L)
        check(text == "■ 턴 언데드\n" +
            "  오늘  8회 · 성공 63% · 경험치 오름 67%\n" +
            "  7일  12회 · 성공 63% · 경험치 오름 50%\n" +
            "  (성공은 맞은 빛으로 본 추정이에요. 경험치는 ATS가 잡은 것도 섞여요)\n\n")
    }
}
