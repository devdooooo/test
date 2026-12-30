package com.devdooooo.hunt

import android.view.*
import android.widget.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** 사냥 중 실시간 설정 창: 보이는 때, 저장 전에는 안 바뀌고 저장하면 바로 반영, 위험하면 닫힘, 창 자리를 누를 때 비킴 (Doo 12/25) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w780dp-h360dp-land-xxhdpi")
class LiveWindowTest {
    private fun tick(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private fun windows(): List<View> {
        val g = Class.forName("android.view.WindowManagerGlobal"); val i = g.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST") return (g.getDeclaredField("mViews").apply { isAccessible = true }.get(i) as List<View>).toList()
    }
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun panel() = windows().lastOrNull { w -> all(w).any { it is TextView && (it.text == "실시간 설정" || it.text == "저장했어요") } }
    private fun shown() = panel()?.visibility == View.VISIBLE
    private fun text(l: String) = all(panel()!!).filterIsInstance<TextView>()
        .first { it.text == l && it.isShown }
    private fun click(l: String) { text(l).performClick(); tick(20) }
    private fun header(group: LiveGroup): View = all(panel()!!).single {
        it.contentDescription == "${group.title}, 펼쳐짐" ||
            it.contentDescription == "${group.title}, 접힘"
    }

    private fun expand(group: LiveGroup) {
        val view = header(group)
        if (view.contentDescription == "${group.title}, 접힘") {
            check(view.performClick())
            tick(50)
        }
        check(view.contentDescription == "${group.title}, 펼쳐짐")
    }

    private fun rowName(name: String) = all(panel()!!).filterIsInstance<TextView>()
        .first { it.isShown && (it.text == name || it.contentDescription == name) &&
            it.parent is ViewGroup && (it.parent as ViewGroup).getChildAt(0) === it }

    /** [name] 줄에서 [n]번째 칸 (1 = −, 2 = 값, 3 = +) */
    private fun cell(name: String, n: Int) =
        (rowName(name).parent as ViewGroup).getChildAt(n) as TextView
    private fun bar() = windows().flatMap { all(it) }.first { v -> v is BarButton && all(v).any { it is TextView && it.text == "설정" } }

    private fun field(h: Hunter, n: String, v: Any?) = HunterBase::class.java.getDeclaredField(n).apply { isAccessible = true }.set(h, v)
    private fun urgent(h: Hunter): Urgent? = try { HunterBase::class.java.getDeclaredMethod("checkUrgent").apply { isAccessible = true }.invoke(h); null }
        catch (e: java.lang.reflect.InvocationTargetException) { e.targetException as Urgent }
    private fun screen(hp: Int, ats: Boolean = true) { CaptureService.reading = Reading(Zone.COMBAT, 50, hp, ats) }

    /** 실제 사냥 대신 끝나지 않는 작업 + 감시만 켬 */
    private fun hunting(s: TapService, admin: Boolean = false) {
        if (admin) {
            s.getSharedPreferences("lic", 0).edit().putString("serverUrl", "https://x").putBoolean("sAdmin", true).putLong("sAt", System.currentTimeMillis()).commit()
            Prefs(s).admin = true
        }
        s.front.packages = { listOf("com.ncsoft.lineageclassic") }
        TapService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(s); tick(50)
        Hunter::class.java.getDeclaredField("job").apply { isAccessible = true }.set(s.hunter, kotlinx.coroutines.Job())
        s.refreshPlay(); tick(50)
    }
    private fun ready(s: TapService) {
        val p = Prefs(s); val make = { HuntGuard(p.hpReturn, 1, DangerTele.of(p)) { true } }
        field(s.hunter, "guardMaker", make); s.hunter.huntGuard = make(); field(s.hunter, "huntReady", true)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun openEditSave() {
        val s = Robolectric.buildService(App.service).create().get(); val p = Prefs(s)
        p.hpReturn = 35; p.hpTele = false; p.teleHpDrop = 0; p.attackTele = false
        hunting(s); screen(80)
        bar().performClick(); tick(50); check(!shown()) { "준비 전인데 보임" }
        ready(s); tick(800); check(shown()) { "사냥이 시작됐는데 안 보임" }
        expand(LiveGroup.RETURN)
        // 고쳐도 저장 전에는 그대로
        repeat(5) { cell("귀환 HP", 3).performClick() }; tick(20)
        check(cell("귀환 HP", 2).text == "40%" && p.hpReturn == 35)
        screen(38); check(urgent(s.hunter) == null) { "저장 전인데 반영됨" }
        // 이동·구매 중이나 HP를 못 읽을 땐 숨고, 고치던 값은 남음
        s.hunter.huntGuard = null; check(!shown()); ready(s); urgent(s.hunter); check(shown() && cell("귀환 HP", 2).text == "40%")
        screen(0); urgent(s.hunter); check(!shown()); screen(39); urgent(s.hunter); check(shown())
        // 저장 → 다음 판독부터 바로
        val beforeSave = LivePanel.saveCount
        click("저장"); check(p.hpReturn == 40 && shown())
        check(LivePanel.saveCount == beforeSave + 1)
        click("저장")
        check(LivePanel.saveCount == beforeSave + 1) { "변경 없이 저장 횟수가 늘어남" }
        screen(38); val u = urgent(s.hunter)
        check(u != null && u.home) { "저장했는데 반영 안 됨" }; check(!shown()) { "위험한데 창이 남음" }
        // 닫힌 뒤엔 저절로 다시 안 뜸. 다시 열면 그대로
        screen(90); urgent(s.hunter); tick(1500); check(!shown())
        bar().performClick(); tick(50); check(shown())
        cell("귀환 HP", 3).performClick(); tick(20); click("취소"); check(panel() == null && p.hpReturn == 40)
        check(LivePanel.saveCount == beforeSave + 1) { "취소했는데 저장 횟수가 늘어남" }
        bar().performClick(); tick(50); check(cell("귀환 HP", 2).text == "40%")
        // 사냥이 끝나면 없어짐
        s.onHuntEnded("시험", true); tick(50); check(panel() == null)
        CaptureService.reading = null
    }

    @Test fun modeChangesWithoutRebuildingWindow() {
        val s = Robolectric.buildService(App.service).create().get()
        val p = Prefs(s)
        p.pcRoom = false
        hunting(s); screen(80); ready(s)
        bar().performClick(); tick(50)
        check(shown())

        val window = panel()!!
        val sc = all(window).filterIsInstance<ScrollView>().single()
        val before = LivePanel.saveCount
        val names = listOf("사냥터 선택", "사냥 준비", "사냥 중", "귀환 조건",
            "문제 생겼을 때", "종료 · 알림")
        val headings = all(sc).mapNotNull { it.contentDescription?.toString() }
            .filter { it.endsWith(", 펼쳐짐") || it.endsWith(", 접힘") }
        check(headings.map { it.substringBefore(", ") } == names)
        expand(LiveGroup.PLACE)

        fun places() = all(window).filterIsInstance<TextView>()
            .filter { it.text == "사냥터" && it.isShown }

        check(places().size == 1)
        check(cell("던전", 2).text == "일반 · 축순")
        cell("던전", 3).performClick(); tick(20)
        check(panel() === window)
        check(all(window).filterIsInstance<ScrollView>().single() === sc)
        check(places().size == 1)
        check(cell("던전", 2).text == "PC방 · 오라클")
        check(!p.pcRoom)
        check(LivePanel.saveCount == before)

        click("취소")
        check(!p.pcRoom && panel() == null)
        check(LivePanel.saveCount == before)

        bar().performClick(); tick(50)
        check(cell("던전", 2).text == "일반 · 축순")
        cell("던전", 3).performClick(); tick(20)
        click("저장")
        check(p.pcRoom)
        check(LivePanel.saveCount == before + 1)

        s.onHuntEnded("시험", true); tick(50)
        CaptureService.reading = null
    }

    @Test fun purchaseRowsFollowEditedToggle() {
        val s = Robolectric.buildService(App.service).create().get()
        val p = Prefs(s)
        hunting(s); screen(80); ready(s)
        bar().performClick(); tick(50)

        val window = panel()!!
        expand(LiveGroup.PREPARE)
        val items = App.liveItems(p)
        val on = items.indexOfFirst {
            it.group == LiveGroup.PREPARE && it.kind == LiveKind.Toggle &&
                it.name.endsWith("자동 구매") && !it.name.contains("(마법)")
        }
        check(on >= 0)
        val toggle = items[on]
        val less = items[on + 1]
        val keep = items[on + 2]
        val original = toggle.get(p)

        fun visible(name: String) = all(window).filterIsInstance<TextView>()
            .any { it.text == name && it.isShown }

        if (original == 1) {
            cell(toggle.name, 1).performClick(); tick(20)
        }
        check(!visible(less.name) && !visible(keep.name))
        cell(toggle.name, 1).performClick(); tick(20)
        check(visible(less.name) && visible(keep.name))
        check(panel() === window)
        check(toggle.get(p) == original)

        val sc = all(window).filterIsInstance<ScrollView>().single()
        sc.scrollTo(0, 30)
        val position = sc.scrollY
        cell(less.name, 3).performClick(); tick(20)
        check(sc.scrollY == position)
        check(panel() === window)

        s.onHuntEnded("시험", true); tick(50)
        CaptureService.reading = null
    }

    /** 위험 텔레포트는 사냥이 이어지므로 창과 고치던 값이 남고, 귀환일 때만 닫힘 */
    @Test fun teleportKeepsWindow() {
        val s = Robolectric.buildService(App.service).create().get(); val p = Prefs(s)
        p.hpReturn = 35; p.hpTele = false; p.teleHpDrop = 8; p.attackTele = false
        hunting(s); screen(95); ready(s); bar().performClick(); tick(50); check(shown())
        expand(LiveGroup.RETURN)
        cell("귀환 HP", 3).performClick(); tick(20)
        // 한 장만 떨어진 값은 잘못 읽은 것일 수 있어 다음 화면까지 봄
        urgent(s.hunter); screen(80); check(urgent(s.hunter) == null); tick(150); screen(80); val u = urgent(s.hunter)
        check(u != null && !u.home) { "텔레포트가 아님" }; tick(50)
        check(shown() && cell("귀환 HP", 2).text == "36%") { "텔레포트에 창이 닫힘" }
        screen(30); val r = urgent(s.hunter); check(r != null && r.home); tick(50); check(!shown())
        CaptureService.reading = null
    }

    /** 창 자리를 누를 땐 먼저 숨기고 80ms 뒤, 창 밖은 지금처럼 바로 */
    @Test fun tapUnderWindow() {
        val s = Robolectric.buildService(App.service).create().get()
        hunting(s); screen(80); ready(s); bar().performClick(); tick(50); check(shown())
        val sh = Shadows.shadowOf(s as android.accessibilityservice.AccessibilityService); fun n() = sh.gesturesDispatched.size
        check(s.canTapNow())
        s.checkingRejoin = true
        check(!s.canTapNow()) { "캐릭터 확인 중에는 게임 입력을 막아야 해요" }
        s.checkingRejoin = false
        val scr = Util.screenSize(s); val m = Layout.of(scr.x, scr.y); val n0 = n()
        s.tap(m.x(1800f), m.y(950f)); check(n() == n0 + 1 && shown()) { "창 밖인데 늦거나 숨음" }
        s.tap(m.x(800f), m.y(400f)); check(n() == n0 + 1 && !shown()); tick(100); check(n() == n0 + 2 && !shown())
        tick(1000); check(shown()) { "다시 안 보임" }
        CaptureService.reading = null
    }

    @Test fun onlyOneSectionAndDraftSurviveResize() {
        val s = Robolectric.buildService(App.service).create().get()
        val p = Prefs(s)
        p.hpReturn = 35
        p.hpTele = false
        hunting(s)
        screen(80)
        ready(s)
        bar().performClick()
        tick(50)
        try {
            fun opened() = LiveGroup.values().filter {
                header(it).contentDescription == "${it.title}, 펼쳐짐"
            }
            fun visible(name: String) = all(panel()!!).filterIsInstance<TextView>()
                .any { it.isShown && it.text == name }

            check(opened() == listOf(LiveGroup.HUNT))
            check(visible("HP 낮으면 텔레포트"))
            check(!visible("텔레포트 HP"))
            cell("HP 낮으면 텔레포트", 1).performClick()
            tick(20)
            check(visible("텔레포트 HP"))
            check(!p.hpTele)

            expand(LiveGroup.RETURN)
            check(opened() == listOf(LiveGroup.RETURN))
            check(!visible("HP 낮으면 텔레포트"))
            cell("귀환 HP", 3).performClick()
            tick(20)
            expand(LiveGroup.TROUBLE)
            val summary = (header(LiveGroup.RETURN) as ViewGroup).getChildAt(2) as TextView
            check(summary.currentTextColor == android.graphics.Color.YELLOW)
            check(summary.text.contains("HP 36%"))

            header(LiveGroup.TROUBLE).performClick()
            tick(20)
            check(opened().isEmpty())
            expand(LiveGroup.RETURN)
            s.live.beginResize()
            tick(50)
            s.live.endResize()
            tick(50)
            check(opened() == listOf(LiveGroup.RETURN))
            check(cell("귀환 HP", 2).text == "36%")
            check(p.hpReturn == 35)
            click("저장")
            check(p.hpReturn == 36 && p.hpTele)
            expand(LiveGroup.HUNT)
            check(visible("텔레포트 HP"))
        } finally {
            s.onHuntEnded("시험", true)
            tick(50)
            CaptureService.reading = null
        }
    }

    @Test fun newCommonItemsSaveOnlyOnButton() {
        val s = Robolectric.buildService(App.service).create().get()
        val p = Prefs(s)
        p.deathResume = false
        p.deathWaitMin = 10
        p.maxTurns = 0
        hunting(s)
        screen(80)
        ready(s)
        bar().performClick()
        tick(50)
        try {
            expand(LiveGroup.TROUBLE)
            val wait = all(panel()!!).filterIsInstance<TextView>()
                .single { it.contentDescription == "사망 후 대기" }
            check(!wait.isShown)
            cell("사망 후 재개", 1).performClick()
            tick(20)
            check(wait.isShown)
            cell("사망 후 대기", 3).performClick()
            tick(20)
            expand(LiveGroup.FINISH)
            val max = "최대 ${App.unit}"
            check(cell(max, 2).text == "무제한")
            cell(max, 3).performClick()
            tick(20)
            check(!p.deathResume && p.deathWaitMin == 10 && p.maxTurns == 0)
            click("저장")
            check(p.deathResume && p.deathWaitMin == 11 && p.maxTurns == 1)
        } finally {
            s.onHuntEnded("시험", true)
            tick(50)
            CaptureService.reading = null
        }
    }

    private fun picture(name: String, admin: Boolean = false) {
        val s = Robolectric.buildService(App.service).create().get(); val p = Prefs(s)
        hunting(s, admin); screen(80); ready(s); bar().performClick(); tick(50); check(shown())
        val scr = Util.screenSize(s); val out = android.graphics.Bitmap.createBitmap(scr.x, scr.y, android.graphics.Bitmap.Config.ARGB_8888)
        fun draw(part: String) {
            val c = android.graphics.Canvas(out); out.eraseColor(0)
            for (v in windows()) {
                val lp = v.layoutParams as WindowManager.LayoutParams; if (v.visibility != View.VISIBLE || lp.width == 0) continue
                fun spec(n: Int) = if (n > 0) View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY) else View.MeasureSpec.makeMeasureSpec(4000, View.MeasureSpec.AT_MOST)
                v.measure(spec(lp.width), spec(lp.height)); v.layout(0, 0, v.measuredWidth, v.measuredHeight)
                if (v === panel()) all(v).filterIsInstance<ScrollView>().first().let { sc ->
                    if (part == "2") sc.scrollTo(0, 99999)
                    println("[$name] 창 ${lp.x},${lp.y} ${lp.width}x${lp.height} · 내용 ${sc.getChildAt(0).height} / 보이는 높이 ${sc.height}")
                    // 글이 잘리거나 두 줄로 넘어간 줄 찾기
                    for (t in all(sc).filterIsInstance<TextView>()) if (t.isShown && (t.lineCount > 1 || t.height < t.lineHeight)) println("  두 줄: ${t.text}")
                }
                val y = if (lp.gravity and Gravity.BOTTOM == Gravity.BOTTOM) scr.y - lp.y - v.height else lp.y
                c.save(); c.translate(lp.x.toFloat(), y.toFloat()); v.draw(c); c.restore()
            }
            java.io.File("build/live").apply { mkdirs() }.resolve("${App.id}_${name}_$part.png").outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        for (i in 1..40) s.logRow(if (i % 6 == 0) "[텔레포트] 퍼플 F8 누름 · 남은 화살 4411개" else "MP93 HP83 화살${4400 + i} ATS ON"); tick(20)
        expand(LiveGroup.RETURN)
        repeat(5) { cell("귀환 HP", 3).performClick() }; tick(20); draw("1"); draw("2")
        CaptureService.reading = null
    }
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Test fun drawPhone() = picture("phone")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Test fun drawPhoneAdmin() = picture("phone_admin", true)
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w870dp-h725dp-land-400dpi") @Test fun drawFold() = picture("fold")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w1400dp-h876dp-land-xhdpi") @Test fun drawTablet() = picture("tablet")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w1400dp-h876dp-land-xhdpi") @Test fun drawTabletAdmin() = picture("tablet_admin", true)
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w870dp-h725dp-land-400dpi") @Test fun drawFoldAdmin() = picture("fold_admin", true)
}
