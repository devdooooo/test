package com.devdooooo.hunt

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** 플로팅 바 [키설정] 팝업과, 예전 단축키 설정이 그대로 이어지는지 (Doo 12/23) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class KeySetupTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun old(vararg kv: Pair<String, Any>) = app.getSharedPreferences("cfg", 0).edit().apply {
        for ((k, v) in kv) if (v is Int) putInt(k, v) else putString(k, v as String)
    }.commit()

    @Test fun defaultsAreUnchanged() {
        val p = Prefs(app)
        check(p.placeText(Spot.TELEPORT) == "F2 탭 F11" && p.placeText(Spot.TALK_SCROLL) == "F2 탭 F9" && p.placeText(Spot.WHET) == "F2 탭 F12")
        check(p.placeText(Spot.PARTY) == "F2 탭 F5" && p.placeText(Spot.TELE) == "F1 탭 F11" && p.placeText(Spot.HEAL) == "F1 탭 F6")
        check(p.placeText(Spot.ATS) == "Alt+G" && p.placeText(Spot.INVEN) == "Tab" && p.key(Spot.SOUL) == Key.NONE)
        check(p.stPlace(Stock.ARROW) == "F1 탭 F7" && p.stPlace(Stock.RED) == "F1 탭 F5" && p.stPlace(Stock.TELE) == "F2 탭 F11")
        check(KeyItem.values().all { it.clash(p, it.saved(p)) == null }) { "처음 설정에 겹치는 칸이 있음" }
    }

    /** 키를 바꿔 쓰던 사람: 칸은 그대로, 탭 여는 키를 바꿔 뒀으면 그 번호로 */
    @Test fun savedKeysSurviveUpdate() {
        old("key_TELEPORT" to "F8", "st_tab_TELE" to 3, "key_TALK_SCROLL" to "F10", "key_TELE" to "F9", "key_PARTY_TAB" to "F3", "key_PARTY" to "F6", "st_slot_ARROW" to 8, "key_TALK_TAB" to "POS")
        val p = Prefs(app)
        check(p.placeText(Spot.TELEPORT) == "F3 탭 F8" && p.placeText(Spot.TALK_SCROLL) == "F2 탭 F10" && p.placeText(Spot.TELE) == "F1 탭 F9")
        check(p.placeText(Spot.PARTY) == "F3 탭 F6" && p.stPlace(Stock.ARROW) == "F1 탭 F8" && p.key(Spot.TALK_TAB) == Key.POS)
    }
    @Test fun changedTabButtonsBecomeNumbers() {
        old("key_TALK_TAB" to "F3", "key_TAB3" to "F2", "st_tab_RET" to 3)
        repeat(2) {
            val p = Prefs(app)
            check(p.tab(Spot.TELEPORT) == 3 && p.tab(Spot.TALK_SCROLL) == 3 && p.tab(Spot.WHET) == 3 && p.stTab(Stock.RET) == 2 && p.tab(Spot.PARTY) == 2)
            check(p.key(Spot.TALK_TAB) == Key.F2 && p.key(Spot.TAB3) == Key.F3)
        }
    }
    @Test fun noTabButtonMeansF1() {
        old("key_TALK_TAB" to "NONE")
        Prefs(app).let { check(it.tab(Spot.TALK_SCROLL) == 1 && it.tab(Spot.TELEPORT) == 1) }
    }

    // ---------- 팝업 ----------
    private fun windows(): List<View> {
        val g = Class.forName("android.view.WindowManagerGlobal"); val i = g.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST") return (g.getDeclaredField("mViews").apply { isAccessible = true }.get(i) as List<View>).toList()
    }
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun texts() = windows().flatMap { all(it) }.filterIsInstance<TextView>().map { it.text.toString() }
    private fun tap(l: String) { windows().flatMap { all(it) }.first { it.contentDescription == l && it.hasOnClickListeners() }.performClick(); ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS) }
    private fun seen(t: String) = check(texts().any { it.contains(t) }) { "'$t' 안 보임: ${texts()}" }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun walkThrough() = walk()
    /** 높이가 작은 폰(1080px, 3배)에서도 한 화면에 */
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    @Test fun walkThroughSmall() = walk("small_")

    private fun walk(size: String = "") {
        val s = Robolectric.buildService(App.service).create().get()
        val k = KeySetup(s); val p = Prefs(s)
        k.open(); seen("축순  (1 / 12)"); seen("현재 설정: F2 탭 F11"); picture("${size}1_축순")
        check(texts().none { it == "안 씀" }) { "축순은 꼭 필요" }
        // 이미 쓰는 칸 → 알려 주고, 한 번 더 눌러야 저장
        tap("F9"); seen("'말하는 두루마리'와 겹치는 칸"); tap("저장"); seen("그대로 저장"); picture("${size}2_겹침")
        check(p.placeText(Spot.TELEPORT) == "F2 탭 F11")
        tap("F1"); tap("F10"); tap("저장")
        check(p.placeText(Spot.TELEPORT) == "F1 탭 F10" && p.stPlace(Stock.TELE) == "F1 탭 F10")
        seen("말하는 두루마리  (2 / 12)"); seen("✓ 저장 완료: 축순 F1 탭 F10")
        tap("F3"); tap("건너뛰기"); check(p.placeText(Spot.TALK_SCROLL) == "F2 탭 F9")
        seen("귀환 주문서  (3 / 12)"); tap("안 씀"); tap("저장"); check(!p.isOn(Spot.BUY_RET))
        seen("순간이동  (4 / 12)"); tap("F2"); tap("F7"); seen("F1 탭에 두면 더 빨라요"); tap("저장")
        check(p.placeText(Spot.TELE) == "F2 탭 F7" && p.stPlace(Stock.TP) == "F2 탭 F7")
        seen("화살  (5 / 12)"); picture("${size}3_화살"); tap("F2"); tap("F8"); tap("저장"); check(p.stPlace(Stock.ARROW) == "F2 탭 F8")
        repeat(4) { tap("건너뛰기") }
        seen("소울  (10 / 12)"); tap("저장"); check(p.key(Spot.SOUL) == Key.NONE)
        tap("F3"); tap("저장"); seen("단축키를 골라 주세요."); tap("F5"); tap("저장"); check(p.placeText(Spot.GHEAL) == "F3 탭 F5")
        // 리무브 키를 저장하면 커스에 걸렸을 때 할 일도 물음
        seen("리무브  (12 / 12)"); tap("F3"); tap("F6"); tap("저장"); check(p.placeText(Spot.DEBUFF_FIX) == "F3 탭 F6")
        seen("커스에 걸리면 어떻게 할까요?"); seen("✓ 귀환"); picture("${size}5_커스")
        tap("텔레포트 후 리무브"); check(p.debuffMode == 1)
        // 마지막 목록 → 틀린 줄을 눌러 고치면 다시 목록으로
        seen("설정 완료"); seen("F3 탭 F5"); picture("${size}4_목록")
        tap("고치기 귀환 주문서"); tap("F12"); tap("저장"); check(p.isOn(Spot.BUY_RET)); seen("설정 완료")
        tap("고치기 리무브"); tap("저장"); seen("✓ 텔레포트 후 리무브"); tap("건너뛰기"); check(p.debuffMode == 1); seen("설정 완료")
        tap("고치기 리무브"); tap("저장"); tap("귀환"); check(p.debuffMode == 0); seen("설정 완료")
        p.debuffOn = false; tap("고치기 리무브"); tap("저장"); seen("디버프 감지가 꺼져"); picture("${size}6_감지꺼짐"); tap("건너뛰기"); p.debuffOn = true
        tap("고치기 리무브"); tap("안 씀"); tap("저장"); seen("설정 완료"); check(p.key(Spot.DEBUFF_FIX) == Key.NONE)   // 안 쓰면 묻지 않음
        tap("완료"); check(!k.isOpen)
        // [종료]: 닫고, 저장한 것은 남음
        k.open(); tap("F1"); tap("F9"); tap("저장"); tap("F2"); tap("종료")
        check(!k.isOpen && p.placeText(Spot.TELEPORT) == "F1 탭 F9" && p.placeText(Spot.TALK_SCROLL) == "F2 탭 F9")
    }

    /** 아래 버튼이 늘 화면 안에 있고 퀵슬롯(오른쪽 아래)을 가리지 않음 */
    private fun picture(name: String) {
        val v = windows().last(); val lp = v.layoutParams as WindowManager.LayoutParams
        v.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(lp.height, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, lp.width, lp.height)
        val scr = Util.screenSize(app)
        check(lp.x + lp.width <= Layout.of(scr.x, scr.y).x(1585f)) { "퀵슬롯을 가림" }
        val body = all(v).first { it is android.widget.ScrollView } as ViewGroup
        println("[$name] 창 ${lp.width}x${lp.height} · 내용 ${body.getChildAt(0).height} / 보이는 높이 ${body.height}")
        val b = android.graphics.Bitmap.createBitmap(lp.width, lp.height, android.graphics.Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(b))
        java.io.File("build/keysetup").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        check(body.getChildAt(0).height <= body.height) { "한 화면에 안 들어감" }
    }
}
