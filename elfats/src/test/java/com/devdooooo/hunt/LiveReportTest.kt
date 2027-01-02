package com.devdooooo.hunt

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.*
import android.widget.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** 사냥 중과 정지 뒤 리포트 창, 설정 창 전환과 기록 유지 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveReportTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private fun tick(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private fun windows(): List<View> {
        val g = Class.forName("android.view.WindowManagerGlobal"); val i = g.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST") return (g.getDeclaredField("mViews").apply { isAccessible = true }.get(i) as List<View>).toList()
    }
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun texts(v: View) = all(v).filterIsInstance<TextView>().map { it.text.toString() }
    private fun panel() = windows().lastOrNull { "경험치 분석" in texts(it) }
    private fun settings() = windows().lastOrNull { "실시간 설정" in texts(it) }
    private fun shown(v: View?) = v?.visibility == View.VISIBLE
    private fun click(l: String) { all(panel()!!).filterIsInstance<TextView>().first { it.text == l }.performClick(); tick(20) }
    private fun bar(l: String) = windows().flatMap { all(it) }.first { v -> v is BarButton && l in texts(v) }
    private fun field(h: Hunter, n: String, v: Any?) = HunterBase::class.java.getDeclaredField(n).apply { isAccessible = true }.set(h, v)

    private fun hunting(admin: Boolean = false): TapService {
        val s = Robolectric.buildService(App.service).create().get()
        if (admin) {
            s.getSharedPreferences("lic", 0).edit().putString("serverUrl", "https://x").putBoolean("sAdmin", true).putLong("sAt", System.currentTimeMillis()).commit()
            Prefs(s).admin = true
        }
        s.front.packages = { listOf("com.ncsoft.lineageclassic") }
        TapService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(s); tick(50)
        Hunter::class.java.getDeclaredField("job").apply { isAccessible = true }.set(s.hunter, kotlinx.coroutines.Job())
        s.refreshPlay(); tick(50)
        CaptureService.reading = Reading(Zone.COMBAT, 50, 80, true)
        return s
    }
    private fun ready(s: TapService, on: Boolean) {
        val p = Prefs(s); val make = { HuntGuard(p.hpReturn, 1, DangerTele.of(p)) { true } }
        field(s.hunter, "guardMaker", if (on) make else null); field(s.hunter, "huntReady", on)
        s.hunter.huntGuard = if (on) make() else null
        tick(800)
    }

    @Before fun clean() { Report.clear(ctx); CaptureService.reading = null }
    @After fun end() { windows().forEach { v -> runCatching { (ctx.getSystemService(android.content.Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(v) } }; Report.clear(ctx); CaptureService.reading = null }

    private val hour = 3_600_000L
    private fun sample(s: TapService) {
        val now = System.currentTimeMillis(); val today = Report.dayStart(now)
        fun turn(end: Long, g: Double, a: Int, b: Int, e: Double) = Report.add(s, Report.Turn(end, 27 * 60_000L, 20 * 60_000L, g, Report.Exp(56, e), Report.Exp(56, e + g), nalppa = a, mamul = b))
        for (d in 6 downTo 1) { for (k in 1..3) turn(today - d * 24 * hour + k * hour, 1.5 + d * 0.1 + k * 0.05, k % 2, k, 20.0 + (6 - d) * 3 + k)
            HuntStats.addPicked(s, Picked(d % 4, d + 3), today - d * 24 * hour + hour) }
        for (k in 1..5) turn(minOf(now, today + k * 60_000L), 1.9 + k * 0.03, k % 2, 3 - k % 3, 40.0 + k)
        HuntStats.addPicked(s, Picked(3, 9), now)
        repeat(12) { HuntStats.addHunt(s, "그림자 신전 1층", false, 56, 2.05, 20 * 60_000L, 60_000L) }
        repeat(8) { HuntStats.addHunt(s, "버림받은 자들의 땅:심연", true, 56, 1.72, 20 * 60_000L, 60_000L) }
        repeat(6) { HuntStats.addHunt(s, "버림받은 자들의 땅:심연", false, 56, 1.55, 20 * 60_000L, 90_000L) }
        repeat(3) { HuntStats.addHunt(s, "그림자 신전 2층", false, 56, 1.2, 20 * 60_000L, 200_000L) }
        HuntStats.addHunt(s, "그림자 신전 2층", false, 55, 9.0, 20 * 60_000L, 0L)
        s.hunter.huntLive.apply {
            begin("그림자 신전 1층", false); base(Report.Exp(56, 45.2323))
            for (i in 1..150) { time(i * 5_000L); read(Report.Exp(56, 45.2323 + i * 0.0081 + (i % 7) * 0.0004)) }
            time(754_000L); pick(Picked(1, 2))
        }
    }
    private fun save(name: String, v: View = panel()!!, long: Boolean = false) {
        val w = v.layoutParams as WindowManager.LayoutParams
        fun spec(n: Int) = if (n > 0) View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY) else View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        v.measure(spec(w.width), spec(if (long) w.height * 5 / 2 else w.height)); v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        (System.getenv("REPORT_IO")?.let { File(it, "shots") } ?: File("build/preview")).apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun onlyWhileHunting() {
        val s = hunting()
        bar("리포트").performClick(); tick(50); check(!shown(panel())) { "사냥 전인데 보임" }
        ready(s, true); check(shown(panel())) { "사냥이 시작됐는데 안 보임" }
        ready(s, false); check(!shown(panel())) { "마을인데 보임" }
        ready(s, true); check(shown(panel())) { "다음 사냥에 다시 안 보임" }
        // 위험 귀환이면 숨었다가 다음 사냥에 다시
        s.live.close(); check(!shown(panel())); ready(s, false); ready(s, true); check(shown(panel()))
        // 창 자리를 누르면 잠깐 비킴
        val lp = panel()!!.layoutParams as WindowManager.LayoutParams
        check(s.live.covers(lp.x + 5f, lp.y + 5f)); s.live.gesture(lp.x + 5f, lp.y + 5f, lp.x + 5f, lp.y + 5f) {}
        check(!shown(panel())); tick(1600); check(shown(panel()))
        click("닫기"); tick(1500); check(!shown(panel()))
    }

    @Test fun oneWindowAtATime() {
        val s = hunting(); ready(s, true)
        bar("리포트").performClick(); tick(50); check(shown(panel()) && !shown(settings()))
        bar("설정").performClick(); tick(50); check(!shown(panel()) && shown(settings()))
        bar("리포트").performClick(); tick(50); check(shown(panel()) && !shown(settings()))
        bar("리포트").performClick(); tick(50); check(!shown(panel()) && !shown(settings()))
        val a = panel()!!.layoutParams as WindowManager.LayoutParams; val b = settings()!!.layoutParams as WindowManager.LayoutParams
        check(listOf(a.x, a.y, a.width, a.height) == listOf(b.x, b.y, b.width, b.height)) { "설정 창과 자리·크기가 다름" }
    }

    private fun tour(size: String, s: TapService) {
        bar("리포트").performClick(); ready(s, true)
        check("아직 순위가 없어요" in texts(panel()!!) && "경험치 읽는 중" in texts(panel()!!)); save("${size}_처음")
        sample(s); tick(1500)
        var t = texts(panel()!!)
        for (w in listOf("그림자 신전 1층", "사냥 12분 34초", "획득  날빠 1개 · 마물 2개", "Lv.56 기록", "PC방", "사냥 중", "12회", "+5.86%")) check(w in t) { "$w 없음: $t" }
        check(t.none { it.contains("+27.00%") }) { "다른 레벨 기록이 섞임" }
        check(t.any { it.startsWith("시간당 +5.8") }); save("${size}_실시간")
        click("시간당"); t = texts(panel()!!); check("7일 사냥만" in t && "오늘 5회" in t) { "$t" }; save("${size}_시간당")
        click("일간"); t = texts(panel()!!); check("날빠 3개 · 마물 9개" in t && t.any { it.startsWith("5회 · 2시간") }) { "$t" }; save("${size}_일간")
        click("주간"); t = texts(panel()!!); check("최근 7일" in t && t.any { it.startsWith("23회") }) { "$t" }; save("${size}_주간")
        click("실시간"); check("Lv.56 기록" in texts(panel()!!))
        windows().first { w -> all(w).any { it is BarButton } }.let { save("${size}_버튼줄", it) }
        val now = System.currentTimeMillis()
        val hit = Attack(now, "HP 급감", 81, 70, false, "그림자 신전 1층", true, 5000)
        AttackLog.save(s, hit)
        AttackLog.save(s, hit.copy(at = now + 1, elapsed = 1000))
        AttackLog.confirm(s, now + 1)
        AttackLog.time(s, Report.dayStart(now) + hourOf(now) * 3600000L, Report.dayStart(now) + hourOf(now) * 3600000L + 900000)
        EventLog.clear(s)
        EventLog.add(s, EventLog.Kind.FAIL, "어스 못 봄")
        EventLog.add(s, EventLog.Kind.STOP, "정지 (사용자)")
        fun awaitText(value: String) {
            repeat(200) {
                Thread.sleep(10)
                tick(40)
                if (texts(panel()!!).any { value in it }) return
            }
            error(texts(panel()!!).toString())
        }
        click("공격 리포트")
        awaitText("소울로 보이는 텔레포트 1번")
        save("${size}_공격")
        Prefs(s).debuffOn = false
        val debuff = DebuffTrack({ now }) { AttackLog.debuff(s, it) }
        debuff.seen(listOf("커스 패럴라이즈", "사일런스"), "버림받은 자들의 땅:심연", true)
        debuff.tele(); debuff.remove(); debuff.stuck(); debuff.home(); debuff.gone()
        debuff.seen(listOf("디케이 포션"), "그림자 신전 1층", false)
        awaitText("디버프 2건")
        t = texts(panel()!!)
        for (w in listOf("디버프 감지가 꺼져 있어요", "공격 2건 · 디버프 2건", "버림받은 자들의 땅:심연 · PC방")) check(w in t) { "$w 없음: $t" }
        check(t.any { it.endsWith("커스·사일런스  텔레포트 → 리무브 → 귀환 · 마을에서 풀림") } && t.any { it.endsWith("디케이 포션  결과 모름") }) { "$t" }
        save("${size}_디버프", long = true)
        Prefs(s).debuffOn = true
        click("오류 분석")
        awaitText("어스 받기")
        check(texts(panel()!!).none { "모름" in it })
        save("${size}_오류")
        click("▸ 어스 받기")
        save("${size}_펼침")
        var calls = 0
        lateinit var finish: (Boolean) -> Unit
        s.live.report!!.send = { note, done ->
            check("어스 못 봄" in note)
            calls++
            finish = done
        }
        click("문제 신고")
        click("보내는 중")
        check(calls == 1)
        save("${size}_전송")
        finish(false)
        save("${size}_실패")
        click("다시 보내기")
        finish(true)
        save("${size}_성공")
        click("경험치 분석")
        click("오류 분석")
        awaitText("보냈어요")
        check("▾ 어스 받기" in texts(panel()!!))
        EventLog.add(s, EventLog.Kind.FAIL, "어스 못 봄")
        awaitText("2회")
        check("보냈어요" !in texts(panel()!!))
    }
    @Test fun immediateSettingsReport() {
        val page = SettingsPage()
        page.tab(3)
        val card = page.card("문제 신고")
        check(all(card).none { it is EditText })
        val button = all(card).filterIsInstance<TextView>().first { it.text == "문제 신고" && it.hasOnClickListeners() }
        var count = 0
        lateinit var finish: (Boolean) -> Unit
        page.a.sendReport = { message, done ->
            check(message == GENERAL_NOTE)
            count++
            finish = done
        }
        repeat(2) { button.performClick() }
        check(count == 1 && button.text == "보내는 중")
        check(org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing != true)
        finish(false)
        check(button.text == "다시 보내기")
        page.a.finish()
    }

    @Test fun stopped() {
        val s = hunting()
        s.onHuntEnded("오류", false)
        s.hunter.stop()
        s.refreshPlay()
        tick(800)
        bar("리포트").performClick()
        tick(50)
        check(shown(panel()) && "오늘" in texts(panel()!!))
        click("닫기")
        bar("리포트").performClick()
        tick(50)
        check("주간" in texts(panel()!!))
    }

    @Test fun phoneTabs() = tour("폰", hunting())
    @Config(sdk = [34], qualifiers = "w1600dp-h1200dp-land-280dpi")
    @Test fun tabletTabs() {
        val s = hunting(admin = true); tour("태블릿", s)
        bar("접기").performClick(); tick(20)
        val w = windows().first { v -> all(v).any { it is BarButton } }
        check(all(w).filterIsInstance<BarButton>().filter { b -> generateSequence<View>(b) { it.parent as? View }.all { it.visibility == View.VISIBLE } }.size == 3)
    }

    /** [기록 지우기]는 방금 쓴 공격 기록까지 지움 */
    @Test fun clearRemovesAttacks() {
        val now = System.currentTimeMillis()
        fun settle() { val done = java.util.concurrent.CountDownLatch(1)
            val w = AttackLog::class.java.getDeclaredField("writer").apply { isAccessible = true }.get(AttackLog) as java.util.concurrent.ExecutorService
            w.execute { done.countDown() }; check(done.await(5, TimeUnit.SECONDS)) }
        fun save() = AttackLog.save(ctx, Attack(now, "공격 알림", 80, 80, false, "가", false, -1))
        save(); settle(); check(AttackLog.read(ctx, 0).log.size == 1)
        save(); Report.clear(ctx); settle()
        check(AttackLog.read(ctx, 0).log.isEmpty())
    }

    /** 오래된 판을 하루 한 줄로 줄여도 획득 개수와 순위가 그대로 */
    @Test fun recordsSurviveTrimming() {
        val now = System.currentTimeMillis()
        for (i in 0 until 150) Report.add(ctx, Report.Turn(now - 48 * hour + i, 600_000, 480_000, 0.01, nalppa = 1, mamul = 2))
        val all = Report.all(ctx)
        check(all.size < 150 && all.sumOf { it.nalppa } == 150 && all.sumOf { it.mamul } == 300)
        HuntStats.addHunt(ctx, "가", false, 56, 1.0, 1_800_000, 600_000); HuntStats.addHunt(ctx, "가", false, 56, 1.0, 1_800_000, 600_000)
        HuntStats.addHunt(ctx, "나", true, 56, 2.0, 1_800_000, 0); HuntStats.addHunt(ctx, "나", false, 0, 2.0, 1_800_000, 0)
        HuntStats::class.java.getDeclaredField("cache").apply { isAccessible = true }.set(null, null)   // 앱을 다시 켠 것처럼
        val r = HuntStats.ranking(ctx, 56)
        check(r.map { it.place } == listOf("나", "가") && r[1].n == 2 && Math.abs(r[1].perHour - 1.5) < 1e-9) { "$r" }
        HuntStats.addPicked(ctx, Picked(1, 0), now); HuntStats.addPicked(ctx, Picked(0, 2), now)
        check(HuntStats.picked(ctx, Report.dayStart(now)) == Picked(1, 2))
        Report.clear(ctx); check(HuntStats.ranking(ctx, 56).isEmpty() && !HuntStats.picked(ctx, 0).any)
    }
}
