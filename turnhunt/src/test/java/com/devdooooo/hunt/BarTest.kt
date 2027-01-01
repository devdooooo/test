package com.devdooooo.hunt
import kotlinx.coroutines.launch
import org.junit.Test

/** 퍼플에서만 보이기 등 턴사냥 전용 시험 (바 모양 시험은 공통 BarTestBase) */
class BarTest : BarTestBase() {
    @Test fun entryTeleTiming() {
        val s = service()
        val p = Prefs(s)
        s.hunter.seeTpl = { null }
        p.setKey(Spot.TELE, Key.POS)
        p.setPos(Spot.TELE, 0.5f, 0.5f)
        p.saveKeyPos(mapOf(Key.F1 to (0.1f to 0.5f)))
        fun clock() = android.os.SystemClock.uptimeMillis()
        var oldMax = 0L
        var newMax = 0L
        try {
            for (readMs in listOf(55L, 80L, 105L, 135L, 170L)) {
                for (old in listOf(true, false)) {
                    val pressed = taps(s) {
                        CaptureService.reading = Reading(Zone.COMBAT, 80, 90, false)
                        CaptureService.frameAt = clock()
                        if (!old) s.hunter.prepareEntry(true)
                        val start = clock()
                        kotlinx.coroutines.delay(readMs)
                        CaptureService.reading = Reading(Zone.COMBAT, 80, 90, true, true, at = start)
                        // 예전 100ms 확인 주기와 현재 25ms 주기, 채팅 판독 시간 포함
                        val poll = if (old) 100L else 25L
                        kotlinx.coroutines.delay(poll - readMs % poll + 35)
                        if (old) {
                            s.hunter.press(Spot.TELE, 0)
                            oldMax = maxOf(oldMax, clock() - start)
                        } else {
                            check(s.hunter.ensureAts() != null)
                            newMax = maxOf(newMax, clock() - start)
                        }
                    }
                    check(pressed.count { it == 50 } == 1)
                }
            }
            println("첫 텔 최대 이전 ${oldMax}ms 이후 ${newMax}ms")
            check(newMax <= 500)
        } finally {
            CaptureService.reading = null
            CaptureService.fastUntil = 0
        }
    }

    override fun inlineFront(s: TapService) { s.front.executor = java.util.concurrent.Executor { it.run() } }

    /** 퍼플에서만 보이기: 다른 앱·홈이면 숨고 돌아오면 보임, 알림창·키보드·팝업·모르는 창에는 그대로 */
    @Test fun onlyOnPurple() {
        println("==== 퍼플에서만")
        val s = service()
        var front: List<String?> = listOf(P)
        s.front.packages = { front }; s.front.executor = java.util.concurrent.Executor { it.run() }
        fun go(name: String, f: List<String?>, main: Boolean = false): Int { front = f; MainActivity.shown = main; s.onAccessibilityEvent(null); tick(1500); return show(name).size }
        s.onServiceConnected0(); tick(50)
        check(go("퍼플", listOf(P)) == 1)
        check(go("홈 화면", listOf("com.sec.android.app.launcher")) == 0)
        check(go("퍼플로 돌아옴", listOf(P)) == 1)
        check(go("알림창·잠금 (앱 창 없음)", emptyList()) == 1)
        check(go("우리 앱 팝업", listOf(s.packageName)) == 1)
        check(go("우리 앱 설정 화면", listOf(s.packageName), main = true) == 0)
        go("앱 이름을 못 읽음", listOf(null)); check(go("계속 못 읽음", listOf(null)) + go("계속 못 읽음", listOf(null)) >= 1)
        check(go("다른 앱", listOf("com.kakao.talk")) == 0)
        s.resetOverlay(); tick(1500); check(show("[다시 띄우기]").isEmpty())   // 퍼플을 열어야 보임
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
        s.front.packages = { front }; s.front.executor = java.util.concurrent.Executor { it.run() }
        CaptureService.active = true
        s.onServiceConnected0()
        val now = HunterBase::class.java.getDeclaredMethod("now").apply { isAccessible = true }
        fun clock() = now.invoke(s.hunter) as Long
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)
        fun hold(): BooleanArray { val d = booleanArrayOf(false); scope.launch { s.hunter.waitGame(); d[0] = true }; return d }
        tick(200); val a = hold(); tick(50); check(a[0]) { "퍼플인데 멈춤" }
        front = listOf(null); tick(200); val b = hold(); tick(50); check(b[0]) { "모르는 창인데 멈춤" }
        front = listOf("com.kakao.talk"); s.onAccessibilityEvent(null); tick(200)   // 앱이 바뀌면 시스템이 알려 줌
        val c0 = clock(); val c = hold(); tick(60_000)
        check(!c[0]) { "다른 앱인데 안 멈춤" }; println("[다른 앱 60초] ${s.hunter.status}")
        front = listOf(P); tick(3000); check(c[0]) { "돌아왔는데 안 이어짐" }
        val d = clock() - c0; println("[돌아옴] 사냥 시계는 ${d}ms 만 흐름"); check(d < 3000)
        CaptureService.active = false
    }

    /** 다른 앱이 보이는 순간부터 터치를 막음 (직전 게임 화면 판독이 남아 있어도) */
    @Test fun noTapRightAfterLeaving() {
        val s = service()
        var front: List<String?> = listOf(P)
        s.front.packages = { front }; s.front.executor = java.util.concurrent.Executor { it.run() }
        CaptureService.active = true
        s.onServiceConnected0(); tick(500); check(!s.front.leftGame)
        CaptureService.reading = Reading(Zone.COMBAT, 50, 80, true); CaptureService.frameAt = android.os.SystemClock.uptimeMillis()
        front = listOf("com.kakao.talk"); s.onAccessibilityEvent(null); tick(10)
        check(s.front.leftGame) { "다른 앱인데 터치가 막히지 않음" }
        CaptureService.active = false; CaptureService.reading = null
    }

    /** 기능마다 설정한 퀵슬롯 탭을 먼저 누름, ATS 는 단축키만. 귀환 기본은 F12 (Doo 12/23) */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun tabThenKey() {
        val s = service(); val p = Prefs(s)
        check(p.slotTab == 1 && p.key(Spot.RETURN) == Key.F12 && p.key(Spot.TALK_SCROLL) == Key.F8)
        for ((sp, x) in mapOf(Spot.TELE to 50, Spot.TALK_SCROLL to 60, Spot.ATS to 70)) { p.setKey(sp, Key.POS); p.setPos(sp, x / 100f, 0.5f) }
        fun go(sp: Spot) = taps(s) { s.hunter.press(sp, 700) }.also { println("[누른 순서] ${sp.short} $it") }
        check(go(Spot.TELE) == listOf(50))                      // 퍼플에 F1 버튼이 없으면 탭은 건너뜀
        p.saveKeyPos(mapOf(Key.F1 to (0.1f to 0.5f), Key.F2 to (0.2f to 0.5f)))
        check(go(Spot.TELE) == listOf(10, 50))
        p.slotTab = 2; check(go(Spot.TALK_SCROLL) == listOf(20, 60))
        check(go(Spot.ATS) == listOf(70))
    }

    /** 파란물약: 파란물약 탭 → 단축키 → 쓰던 탭. 탭이 안 열리면 단축키(여관열쇠일 수 있음)를 누르지 않음 (Doo 12/24) */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun bluePotion() {
        val s = service(); val p = Prefs(s)
        check(!p.potionOn && p.potionTab == 3 && p.key(Spot.BLUE_POTION) == Key.F10)
        p.saveKeyPos(mapOf(Key.F1 to (0.1f to 0.5f), Key.F3 to (0.3f to 0.5f), Key.F10 to (0.7f to 0.5f)))
        var state = BluePotion.State.OFF; var ok: Boolean? = null
        s.hunter.potionState = { state }
        fun go(tab: () -> Int?): List<Int> { s.hunter.tabNow = { tab() }; ok = null; return taps(s) { ok = s.hunter.drinkPotion() } }
        // 탭이 잘 바뀜: F3 → F10 → F1
        var n = 0
        state = BluePotion.State.ON
        check(go { if (n++ == 0) 3 else 1 } == listOf(30, 70, 10) && ok == true) { "$ok" }
        // 먹었는데 안 켜짐 (물약 없음)
        n = 0; state = BluePotion.State.OFF
        check(go { if (n++ == 0) 3 else 1 } == listOf(30, 70, 10) && ok == false)
        // F3 탭이 안 열림 → F10 을 안 누름
        val t = go { 1 }; check(70 !in t && t.last() == 10 && ok == false) { "$t" }
    }

    /** HP 위험: ATS를 끄지 않고 여관열쇠부터. 안 되면 귀환 키 → 텔레포트 (Doo 12/25) */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun dangerFirst() {
        val s = service(); val p = Prefs(s)
        HunterBase::class.java.getDeclaredField("dying").apply { isAccessible = true }.set(s.hunter, true)   // 사망 감시(그림 찾기)는 여기서 뺌
        for ((sp, x) in mapOf(Spot.INN_KEY to 40, Spot.TELE to 50, Spot.ATS to 70, Spot.BER to 80, Spot.RETURN to 90)) { p.setKey(sp, Key.POS); p.setPos(sp, x / 100f, 0.5f) }
        fun screen(z: Zone) { CaptureService.reading = Reading(z, 50, 30, z == Zone.COMBAT, false); CaptureService.frameAt = android.os.SystemClock.uptimeMillis() }
        fun safeAfter(ms: Long) = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { kotlinx.coroutines.delay(ms); screen(Zone.SAFE) }
        screen(Zone.COMBAT)
        val inn = taps(s) { safeAfter(1500); s.hunter.goBackNow() }
        println("[여관열쇠 됨] $inn"); check(inn == listOf(40))
        // 여관열쇠로 안전존에 도착해도 ATS가 켜져 있으면 그대로 둠
        screen(Zone.COMBAT)
        val innAts = taps(s) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                kotlinx.coroutines.delay(1500)
                CaptureService.reading = Reading(Zone.SAFE, 50, 30, true, false)
                CaptureService.frameAt = android.os.SystemClock.uptimeMillis()
            }
            s.hunter.goBackNow()
        }
        println("[여관열쇠 됨 · ATS 켜짐] $innAts")
        check(70 !in innAts && innAts == listOf(40)) { "$innAts" }
        screen(Zone.COMBAT)
        val ber = taps(s) { safeAfter(1500); s.hunter.berHome(urgent = true) }
        println("[베르 됨] $ber"); check(ber == listOf(80))
        screen(Zone.COMBAT)
        val no = taps(s) { s.hunter.berHome(urgent = true) }
        println("[다 안 됨] $no"); check(no == listOf(80, 90, 50))
        // 베르 버튼 자리를 모르면 기다리지 않고 바로 귀환 주문서
        p.setKey(Spot.BER, Key.F12); screen(Zone.COMBAT)
        var took = 0L
        val ret = taps(s) { val t0 = android.os.SystemClock.uptimeMillis(); safeAfter(500); s.hunter.berHome(urgent = true); took = android.os.SystemClock.uptimeMillis() - t0 }
        println("[베르 자리 모름] $ret ${took}ms"); check(ret == listOf(90) && took < 2000)
        CaptureService.reading = null
    }

    /** 절대 조건 (Doo 12/25): 안전존에서는 순간이동을 안 누르고, 노멀존에 3초 있으면 귀환 */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun zoneRules() {
        val s = service(); val p = Prefs(s)
        var dialog = false
        s.hunter.seeTpl = { if (dialog && it == "PORTAL_TITLE") Hit(1f, 1f, 1.0) else null }
        for ((sp, x) in mapOf(Spot.INN_KEY to 40, Spot.TELE to 50, Spot.ATS to 70, Spot.TELEPORT to 75, Spot.BER to 80, Spot.RETURN to 90)) { p.setKey(sp, Key.POS); p.setPos(sp, x / 100f, 0.5f) }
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
        println("[귀환 됨] $back"); check(back.first == listOf(70, 80) && back.second!!.safe)
        dialog = true; val talk = wait(8000); println("[대화창] $talk"); check(talk.first == listOf(70) && talk.second == null); dialog = false
        val fail = wait(30_000); println("[안 먹음] $fail"); check(fail.first == listOf(70, 80, 90) && !fail.second!!.safe)
        CaptureService.reading = null
    }
}
