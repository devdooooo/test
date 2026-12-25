package com.devdooooo.hunt
import kotlinx.coroutines.launch
import org.junit.Test

/** 퍼플에서만 보이기 등 요정사냥 전용 시험 (바 모양 시험은 공통 BarTestBase) */
class BarTest : BarTestBase() {
    /** 퍼플에서만 보이기: 다른 앱·홈이면 숨고 돌아오면 보임, 알림창·키보드·팝업·모르는 창에는 그대로 */
    @Test fun onlyOnPurple() {
        println("==== 퍼플에서만")
        val s = service()
        var front: List<String?> = listOf(P)
        s.front.packages = { front }
        fun go(name: String, f: List<String?>, main: Boolean = false): Int { front = f; Front.mainOpen = main; s.onAccessibilityEvent(null); tick(1500); return show(name).size }
        s.onServiceConnected0(); tick(50)
        check(go("퍼플", listOf(P)) == 1)
        check(go("홈 화면", listOf("com.sec.android.app.launcher")) == 0)
        check(go("퍼플로 돌아옴", listOf(P)) == 1)
        check(go("알림창·잠금 (앱 창 없음)", emptyList()) == 1)
        check(go("우리 앱 팝업", listOf(s.packageName)) == 1)
        check(go("우리 앱 설정 화면", listOf(s.packageName), main = true) == 0)
        check(go("앱 이름을 못 읽음", listOf(null)) == 1)
        check(go("다른 앱", listOf("com.kakao.talk")) == 0)
        s.resetOverlay(); tick(1500); check(show("[다시 띄우기]").size == 1)
        go("퍼플", listOf(P))
        // 잠깐(0.3초) 다른 창이 끼어도 깜빡이지 않음
        front = listOf("com.kakao.talk"); s.onAccessibilityEvent(null); tick(300); check(show("0.3초 뒤").size == 1)
        go("퍼플", listOf(P))
        val j = kotlinx.coroutines.Job(); setJob(s.hunter, j); s.refreshPlay()
        check(go("동작 중 퍼플", listOf(P)) == 2); check(go("동작 중 다른 앱", listOf("com.kakao.talk")) == 0); check(go("동작 중 돌아옴", listOf(P)) == 2)
        j.cancel(); tick(800)
        s.hideOverlay(); go("홈", listOf("com.sec.android.app.launcher")); check(go("[끄기] 뒤 퍼플", listOf(P)) == 0)
    }

    /** 사냥 중 다른 앱으로 가면 멈추고, 돌아오면 이어서. 이름을 못 읽으면 안 멈춤 */
    @Test fun pauseWhileAway() {
        val s = service()
        var front: List<String?> = listOf(P)
        s.front.packages = { front }
        CaptureService.active = true
        val now = HunterBase::class.java.getDeclaredMethod("now").apply { isAccessible = true }
        fun clock() = now.invoke(s.hunter) as Long
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)
        fun hold(): BooleanArray { val d = booleanArrayOf(false); scope.launch { s.hunter.holdWhileAway(); d[0] = true }; return d }
        tick(200); val a = hold(); tick(50); check(a[0]) { "퍼플인데 멈춤" }
        front = listOf(null); tick(200); val b = hold(); tick(50); check(b[0]) { "모르는 창인데 멈춤" }
        front = listOf("com.kakao.talk"); tick(200)
        val c0 = clock(); val c = hold(); tick(60_000)
        check(!c[0]) { "다른 앱인데 안 멈춤" }; println("[다른 앱 60초] ${s.hunter.status}")
        front = listOf(P); tick(3000); check(c[0]) { "돌아왔는데 안 이어짐" }
        val d = clock() - c0; println("[돌아옴] 사냥 시계는 ${d}ms 만 흐름"); check(d < 3000)
        CaptureService.active = false
    }

    /** 오라클 이름표를 찾으면 그 자리, 못 찾으면 [위치] 마커 자리를 한 번만. 여관에 막 내린 게 아니면 마커를 누르지 않음 */
    @Test fun oracleMarker() {
        val s = service()
        val w = Util.screenSize(s).x
        var why: String? = null
        /** [npc]·[title] = 그 이미지를 찾을 때마다 차례로 보이는지 (모자라면 안 보임) */
        fun open(arrived: Boolean, npc: List<Boolean> = emptyList(), title: List<Boolean> = emptyList()): List<Int> {
            val n = npc.iterator(); val t = title.iterator()
            return taps(s) { why = s.hunter.openOracle(arrived) { name, _ ->
                kotlinx.coroutines.delay(200)
                val it = if (name == "ORA_NPC") n else t
                if (it.hasNext() && it.next()) Hit(w * 0.7f, 300f, 0.95) else null
            } }
        }
        check(open(true, npc = listOf(true), title = listOf(true)) == listOf(70)); check(why == null) { "$why" }
        check(open(false).isEmpty()); check(why == "오라클을 못 찾음") { "$why" }
        // 못 찾음 → 기본 마커 자리(화면 폭의 50%) → 대화창 열림
        check(open(true, title = listOf(true)) == listOf(50)); check(why == null) { "$why" }
        // 마커를 눌러도 안 열리면 한 번만 누르고 끝
        check(open(true) == listOf(50)); check(why!!.contains("마커 위치")) { "$why" }
        // 이름표를 한 번 눌러 걸어간 뒤 안 보이면 마커를 누르지 않음
        check(open(true, npc = listOf(true)) == listOf(70)); check(why == "오라클을 못 찾음") { "$why" }
        Prefs(s).setPos(Spot.ORACLE, 0.3f, 0.6f)
        check(open(true, title = listOf(true)) == listOf(30))
    }

    /** 앱을 켜 둔 채 접는 폰을 펴면 기본 위치도 편 화면의 게임(4:3)에 맞춰 다시 계산 */
    @Test fun defaultSpotFollowsScreen() {
        val s = service(); val p = Prefs(s)
        fun near(a: Float, b: Float) = kotlin.math.abs(a - b) < 0.003f
        val x0 = p.fx(Spot.ORACLE); val y0 = p.fy(Spot.ORACLE)
        check(near(y0, 779 / 1080f)) { "$x0 $y0" }
        org.robolectric.RuntimeEnvironment.setQualifiers("w1088dp-h906dp-land-xhdpi")
        val z = Util.screenSize(s); println("[편 화면] $z ${p.fx(Spot.ORACLE)} ${p.fy(Spot.ORACLE)}")
        check(z.x == 2176 && z.y == 1812) { "$z" }
        // 접는 폰 캡처에서 이름표를 찾은 자리 (실제 화면 1089, 1264)
        check(near(p.fx(Spot.ORACLE), 1089 / 2176f) && near(p.fy(Spot.ORACLE), 1264 / 1812f))
    }

    /** 무기 칸을 연달아 눌러도 더블클릭(무기 벗겨짐)이 안 되게 1.5초 넘게 띄움 */
    @Test fun weaponNeverDoubleClicked() {
        val s = service()
        s.front.packages = { listOf(P) }
        CaptureService.active = true
        tick(1000)
        val at = ArrayList<Long>()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            repeat(4) { s.hunter.tapWeapon(); at += android.os.SystemClock.uptimeMillis() }
        }
        repeat(400) { tick(25) }
        CaptureService.active = false
        val gaps = at.zipWithNext { a, b -> b - a }
        println("[무기 연달아 4번] 간격 $gaps ms"); check(at.size == 4 && gaps.all { it >= 1500 })
    }

    /** 던전에서 ATS가 안 켜질 때: 2번 누르고 시간 종료로 봄 / 이동 직전에 켜져 보이면 멈추지 않고 이어감 (Doo 12/23) */
    @Test fun atsTimeOver() {
        for (comesBack in listOf(false, true)) {
            val s = service()
            s.front.packages = { listOf(P) }
            Prefs(s).setKey(Spot.ATS, Key.POS)
            CaptureService.active = true
            fun screen(ats: Boolean) { CaptureService.reading = Reading(Zone.COMBAT, 50, 80, ats, false) }
            screen(false); tick(1000)
            DLog.step("시험 $comesBack")
            var pressed2 = 0
            var end: String? = null
            val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                end = try { s.hunter.ensureAts(); "이어서" } catch (e: Stop) { e.msg }
            }
            fun steps() = DLog.recentSteps().takeWhile { !it.contains("시험 $comesBack") }
            repeat(4000) {
                if (end == null) {
                    // 두 번째 누르고 5.6초 뒤(= 이동 직전 확인 때) 아이콘이 다시 보임
                    if (pressed2 == 0 && steps().any { l -> l.contains("ATS 켜기 2") }) pressed2 = it
                    if (comesBack && pressed2 > 0 && it == pressed2 + 112) screen(true)
                    tick(50); Thread.sleep(1)
                }
            }
            job.cancel(); CaptureService.active = false; CaptureService.reading = null
            println("[ATS 안 켜짐, 다시 보임 $comesBack] $end"); steps().reversed().forEach { println("    $it") }
            check(steps().count { it.contains("ATS 켜기") } == 2)
            if (comesBack) check(end == "이어서" && steps().first().contains("사냥 계속")) else check(end!!.contains("ATS 시간이 끝나서 멈췄어요"))
        }
    }

    /** 퀵슬롯에 넣은 행동은 [탭 → 단축키 → F1 탭], ATS 는 단축키만 (Doo 12/23) */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun tabThenKey() {
        val s = service(); val p = Prefs(s)
        // F1 탭 = 10%, F2 탭 = 20%, F3 탭 = 30% 자리
        val at = mapOf(Spot.TAB_RESET to 10, Spot.TALK_TAB to 20, Spot.TAB3 to 30, Spot.TELE to 50, Spot.TALK_SCROLL to 60, Spot.ATS to 70)
        for ((sp, x) in at) { p.setKey(sp, Key.POS); p.setPos(sp, x / 100f, 0.5f) }
        fun go(sp: Spot) = taps(s) { s.hunter.press(sp, 700) }.also { println("[누른 순서] ${sp.short} $it") }
        check(go(Spot.TELE) == listOf(10, 50))
        p.setPlace(Spot.TELE, 3, Key.POS); check(go(Spot.TELE) == listOf(30, 50, 10))
        check(go(Spot.ATS) == listOf(70))
        check(go(Spot.TALK_SCROLL) == listOf(20, 60))          // 목록에서 고른 뒤 F1 로
        check(go(Spot.SOUL).isEmpty())                          // 안 씀
    }

    /** 힐·익힐·리무브는 [탭 → 더블 터치 한 번 → F1 탭]. 한 번만 누르면 자기에게 안 들어감 (Doo 12/25) */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun selfCastIsDoubleTap() {
        val s = service(); val p = Prefs(s)
        for ((sp, x) in mapOf(Spot.TAB_RESET to 10, Spot.TALK_TAB to 20, Spot.HEAL to 50, Spot.GHEAL to 60, Spot.DEBUFF_FIX to 70)) { p.setKey(sp, Key.POS); p.setPos(sp, x / 100f, 0.5f) }
        p.setPlace(Spot.GHEAL, 2, Key.POS)
        val sh = org.robolectric.Shadows.shadowOf(s as android.accessibilityservice.AccessibilityService)
        /** 터치마다 (자리, 누른 횟수) */
        fun go(sp: Spot): List<Pair<Int, Int>> {
            val from = sh.gesturesDispatched.size
            val at = taps(s) { s.hunter.selfCast(sp) }
            return at.zip(sh.gesturesDispatched.drop(from).map { it.description().strokeCount })
        }
        check(go(Spot.HEAL) == listOf(10 to 1, 50 to 2))
        check(go(Spot.GHEAL) == listOf(20 to 1, 60 to 2, 10 to 1))
        check(go(Spot.DEBUFF_FIX) == listOf(10 to 1, 70 to 2))
    }

    /** 위험하면 하던 일을 끊음 → 귀환 주문서를 제일 먼저 누름, 그대로면 텔레포트 (Doo 12/25) */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun dangerFirst() {
        val s = service(); val p = Prefs(s)
        HunterBase::class.java.getDeclaredField("dying").apply { isAccessible = true }.set(s.hunter, true)   // 사망 감시(그림 찾기)는 여기서 뺌
        for ((sp, x) in mapOf(Spot.TAB_RESET to 10, Spot.TALK_TAB to 20, Spot.TAB3 to 30, Spot.TELE to 50, Spot.TALK_SCROLL to 60, Spot.ATS to 70)) { p.setKey(sp, Key.POS); p.setPos(sp, x / 100f, 0.5f) }
        val scr = Util.screenSize(s)
        HunterBase::class.java.getDeclaredField("keys").apply { isAccessible = true }.set(s.hunter, mapOf(fKey(p.stSlot(Stock.RET)) to Hit(scr.x * 0.9f, scr.y * 0.5f, 1.0)))
        fun screen(z: Zone, hp: Int) { CaptureService.reading = Reading(z, 50, hp, z == Zone.COMBAT, false); CaptureService.frameAt = android.os.SystemClock.uptimeMillis() }
        // 10초짜리 일을 하는 중에 HP가 떨어짐 → 0.2초 안에 끊김
        screen(Zone.COMBAT, 90)
        s.hunter.huntGuard = HuntGuard(35, 1, DangerTele(65, 0, false)) { true }
        var got: Urgent? = null; var took = 0L
        val t = taps(s) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { kotlinx.coroutines.delay(1000); screen(Zone.COMBAT, 30); took = android.os.SystemClock.uptimeMillis() }
            try { s.hunter.press(Spot.ATS, 9000) } catch (u: Urgent) { got = u; took = android.os.SystemClock.uptimeMillis() - took }
        }
        println("[위험] ${got?.why} · ${took}ms"); check(got!!.home && took <= 200 && t == listOf(70))
        s.hunter.huntGuard = null
        // 귀환 주문서로 안전존에 옴: ATS·말하는 두루마리는 누르지 않음
        val tab = listOf(10, 20, 30)[p.stTab(Stock.RET) - 1]
        screen(Zone.COMBAT, 30)
        val ok = taps(s) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { kotlinx.coroutines.delay(1500); screen(Zone.SAFE, 30) }
            s.hunter.homeFirst()
        }
        println("[귀환 됨] $ok"); check(ok.take(2) == listOf(tab, 90) && ok.none { it in listOf(50, 60, 70) })
        // 주문서가 없어 그대로 → 텔레포트로 자리를 피함
        screen(Zone.COMBAT, 30)
        val no = taps(s) { s.hunter.homeFirst() }
        println("[귀환 안 됨] $no"); check(no.take(2) == listOf(tab, 90) && 50 in no && 70 !in no)
        CaptureService.reading = null
    }

    /** 절대 조건 (Doo 12/25): 안전존에서는 순간이동을 안 누르고, 노멀존에 3초 있으면 귀환 */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun zoneRules() {
        val s = service(); val p = Prefs(s)
        var dialog = false
        s.hunter.seeTpl = { if (dialog && it == "PORTAL_TITLE") Hit(1f, 1f, 1.0) else null }
        for ((sp, x) in mapOf(Spot.TAB_RESET to 10, Spot.TALK_TAB to 20, Spot.TAB3 to 30, Spot.TELE to 50, Spot.ATS to 70, Spot.TELEPORT to 75)) { p.setKey(sp, Key.POS); p.setPos(sp, x / 100f, 0.5f) }
        val scr = Util.screenSize(s)
        HunterBase::class.java.getDeclaredField("keys").apply { isAccessible = true }.set(s.hunter, mapOf(fKey(p.stSlot(Stock.RET)) to Hit(scr.x * 0.9f, scr.y * 0.5f, 1.0)))
        val tab = listOf(10, 20, 30)[p.stTab(Stock.RET) - 1]
        fun screen(z: Zone, seen: Boolean = true) { CaptureService.reading = Reading(z, 50, 90, false, false, zoneSeen = seen); CaptureService.frameAt = android.os.SystemClock.uptimeMillis() }
        val main = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)
        screen(Zone.SAFE); val safe = taps(s) { s.hunter.press(Spot.TELE, 100) }
        screen(Zone.COMBAT); val fight = taps(s) { s.hunter.press(Spot.TELE, 100) }
        println("[순간이동] 안전존 $safe · 전투존 $fight"); check(50 !in safe && 50 in fight)
        // 축순은 안전존에서도 누름
        screen(Zone.SAFE); check(75 in taps(s) { s.hunter.press(Spot.TELEPORT, 100) })
        fun wait(ms: Long, change: suspend () -> Unit = {}): Pair<List<Int>, LeftNormal?> {
            var left: LeftNormal? = null
            screen(Zone.SAFE); taps(s) { s.hunter.press(Spot.ATS, 600) }   // 앞 시험에서 세던 시간을 지움
            screen(Zone.NORMAL)
            val t = taps(s) { main.launch { change() }; try { s.hunter.press(Spot.ATS, ms) } catch (e: LeftNormal) { left = e } }
            return t to left
        }
        val short = wait(2500); println("[2.5초] $short"); check(short.first == listOf(70) && short.second == null)
        val moved = wait(6000) { kotlinx.coroutines.delay(2000); screen(Zone.NORMAL, false); kotlinx.coroutines.delay(1900); screen(Zone.COMBAT) }
        println("[입장] $moved"); check(moved.first == listOf(70) && moved.second == null)
        val back = wait(20_000) { kotlinx.coroutines.delay(4500); screen(Zone.SAFE) }
        println("[귀환 됨] $back"); check(back.first == listOf(70, tab, 90) && back.second!!.safe)
        dialog = true; val talk = wait(8000); println("[대화창] $talk"); check(talk.first == listOf(70) && talk.second == null); dialog = false
        val fail = wait(30_000); println("[안 먹음] $fail"); check(fail.first == listOf(70, tab, 90, tab, 90) && !fail.second!!.safe)
        CaptureService.reading = null
    }
}
