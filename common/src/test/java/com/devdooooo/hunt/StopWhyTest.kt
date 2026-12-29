package com.devdooooo.hunt

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 멈춘 이유 알림, 판별 로그, 리포트 보관, 화면 모양 (Doo 12/29) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class StopWhyTest {
    private val ctx get() = org.robolectric.RuntimeEnvironment.getApplication()
    private fun flush() { val l = CountDownLatch(1); DLog.afterWrite { l.countDown() }; assertTrue(l.await(20, TimeUnit.SECONDS)) }
    private fun logDir() = File(ctx.filesDir, "log")
    private fun notice(): android.app.Notification? =
        shadowOf(ctx.getSystemService(android.app.NotificationManager::class.java)).getNotification(7)

    @Before fun setUp() { Report.clear(ctx); File(logDir(), "summary.jsonl").delete() }

    @Test fun everyStopHasAReason() {
        mapOf(
            "🧪 경험치가 줄었어요 (Lv.45 50% → Lv.45 45%). 마을에서 멈췄어요." to "경험치 손실",
            "💀 캐릭터가 죽어서 멈췄어요. 게임 화면을 확인해 주세요" to "캐릭터 사망",
            "화면 녹화가 꺼졌어요. ▶ 를 다시 눌러 녹화를 허용해 주세요" to "화면 공유 끊김",
            "📴 폰 화면이 꺼졌어요. 화면을 켜고 ▶ 를 다시 눌러 주세요" to "화면 꺼짐",
            "입장에 3번 실패해 5분 쉬고 다시 했는데 또 3번 실패해서 마을에서 멈췄어요." to "사냥터 입장 실패",
            "ATS가 켜지지 않아요. ATS 버튼, 남은 ATS 시간을 확인해 주세요" to "ATS 문제",
            "MP가 10분 안에 다 차지 않았어요" to "회복 실패",
            "F2 탭 F11에 축순이 없어요. '숫돌' 칸이에요" to "단축키 설정 문제",
            "무기를 3번 수리해도 손상이 남아 마을에서 멈췄어요" to "무기 손상",
            "30초 동안 오류가 계속돼서 말하는 섬 여관으로 이동하고 멈췄어요\n마지막 오류: ATS가 자꾸 꺼져요" to "ATS 문제",
            "???" to "예상하지 못한 문제"
        ).forEach { (msg, title) -> assertEquals(msg, title, StopWhy.of(msg).title) }
    }

    @Test fun alertExplainsWhyAndWhatToDo() {
        val s = Robolectric.buildService(App.service).create().get()
        s.onHuntEnded("ATS가 자꾸 꺼져요", false)
        val n = notice()!!
        assertTrue(n.extras.getCharSequence("android.title").toString().contains("정지 · ATS 문제"))
        val body = n.extras.getCharSequence("android.bigText").toString()
        assertTrue(body.contains("ATS가 자꾸 꺼져요") && body.contains("할 일:"))
        assertEquals("ATS가 자꾸 꺼져요", Prefs(s).lastStop)
    }

    @Test fun suddenStopIsToldToo() {
        val s = Robolectric.buildService(App.service).create().get()
        Prefs(s).running = false
        s.onUnbind(null); assertNull(notice())
        Prefs(s).running = true
        s.onUnbind(null)
        assertTrue(notice()!!.extras.getCharSequence("android.title").toString().contains("접근성 꺼짐"))
        assertFalse(Prefs(s).running)
    }

    @Test fun rawLogKeepsFiftyRoundsAndSummaryKeepsAll() {
        // DLog 는 앞 시험의 폴더를 기억하므로 지금 폴더로 바꿈
        DLog::class.java.getDeclaredField("dir").apply { isAccessible = true }.set(DLog, null)
        DLog.init(ctx); DLog.clear(); flush()
        for (n in 1..53) { DLog.i("내용-$n-"); RoundLog.turn(ctx, n, 600_000, 480_000, 0.1, Report.Exp(45, 10.0), null) }
        RoundLog.stop(ctx, "ATS가 자꾸 꺼져요\n둘째 줄", false)
        flush()
        val raw = File(logDir(), "log.txt").readText()
        assertFalse(raw.contains("내용-3-")); assertTrue(raw.contains("내용-4-")); assertTrue(raw.contains("내용-53-"))
        DLog.clear(); flush()   // 원본을 지워도 요약은 남음
        val rows = File(logDir(), "summary.jsonl").readLines().map { org.json.JSONObject(it) }
        assertEquals(54, rows.size); assertEquals(1, rows[0].getInt("n"))
        assertEquals("ATS 문제", rows.last().getString("why")); assertTrue(rows[0].getString("screen").startsWith("가로 모드"))
    }

    @Test fun reportKeepsHundredAndSameTotals() {
        val day = 86_400_000L; val now = System.currentTimeMillis()
        for (i in 0 until 150) Report.add(ctx, Report.Turn(now - 2 * day + i, 600_000, 480_000, 0.01, Report.Exp(45, 10.0), Report.Exp(45, 10.01)))
        for (i in 0 until 60) Report.add(ctx, Report.Turn(now - 1000 + i, 600_000, 480_000, 0.02))
        val all = Report.all(ctx)
        assertEquals(100, all.count { it.days == 0 }); assertEquals(210, all.sumOf { it.n })
        assertEquals(1, all.count { it.days > 0 }); assertEquals(150 * 0.01 + 60 * 0.02, all.sumOf { it.gain }, 1e-9)
        assertTrue(Report.summary(ctx).contains("· 210회 ·"))
        for (i in 0 until 130) Report.addUndead(ctx, Report.Undead(now - 2 * day + i, 4, 2, 1, 2, 1, i % 2 == 0))
        assertEquals(520, Report.undeads(ctx).sumOf { it.tries }); assertEquals(102, Report.undeads(ctx).size)
        assertEquals(210, Report.all(ctx).sumOf { it.n })
    }

    @Test fun screenShapeTellsModeAndFold() {
        assertEquals("가로 모드 2340x1080 (비율 2.17)", ScreenShape.describe(2340, 1080, false))
        assertEquals("가로 모드 2176x1812 (비율 1.20) · 접는 폰(펼침)", ScreenShape.describe(2176, 1812, true))
        assertEquals("세로 모드 1812x2176 (비율 1.20) · 접는 폰(펼침)", ScreenShape.describe(1812, 2176, true))
        assertTrue(ScreenShape.describe(2316, 904, true).endsWith("접는 폰(접힘)"))
    }
}
