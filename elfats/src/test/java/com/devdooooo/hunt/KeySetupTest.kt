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
        p.saveKeyPos((1..3).associate { fKey(it) to (0.9f to 0.5f) })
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

    // ---------- 틀린 칸 표시 (Doo 12/24) ----------
    private fun board(tab: Int, icons: String) = Board(tab, icons.split(" ").map { n ->
        if (n == "-") Seen(null, mapOf(Icon.KEY to 0.6f), emptyAt = android.os.SystemClock.uptimeMillis())
        else Icon.values().firstOrNull { it.name == n }.let { i -> Seen(i, mapOf((i ?: Icon.ARROW) to if (i == null) 0.6f else 0.98f, Icon.PET to 0.4f)) }
    })
    /** [game] = 탭마다 든 것. 탭 버튼이 눌리면 그 탭이 열림 */
    private fun looking(game: MutableMap<Int, String>): KeySetup {
        val s = Robolectric.buildService(App.service).create().get(); val p = Prefs(s)
        s.front.packages = { listOf("com.ncsoft.community") }
        p.saveKeyPos((1..3).associate { fKey(it) to (0.9f + it / 100f to 0.5f) } + (5..12).associate { fKey(it) to (0.9f to 0.1f) })
        return KeySetup(s).apply {
            val sh = org.robolectric.Shadows.shadowOf(s as android.accessibilityservice.AccessibilityService)
            canLook = { true }; background = { it() }
            look = {
                val b = android.graphics.RectF(); sh.gesturesDispatched.last().description().getStroke(0).path.computeBounds(b, true)
                val tab = Math.round(b.left * 100 / Util.screenSize(s).x) - 90
                game[tab]?.let { board(tab, it) }
            }
        }
    }
    private fun idle(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private val good = mapOf(1 to "RED HEAL ARROW GREATER SOUL FEATHER TP RET", 2 to "PARTY - GREEN WAFER TALK IMP TELE WHET", 3 to "- - - - - - - -")

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun wrongKeys() = wrong()
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    @Test fun wrongKeysSmall() = wrong("small_")
    private fun wrong(size: String = "") {
        // 화살이 F7이 아니라 F6, 힐이 F7. 숫돌 칸에는 헤이스트, 파티 칸은 빈 칸, 귀환은 다 씀
        val game = mutableMapOf(1 to "RED ARROW HEAL GREATER SOUL FEATHER TP -", 2 to "- - GREEN WAFER TALK IMP TELE HASTE", 3 to "- - - - - - - -")
        val k = looking(game); val p = Prefs(app)
        k.open(); seen("지금 키가 맞는지 보고 있어요"); picture("${size}7_보는중")
        idle(8000); seen("빨간 칸 4개를 고쳐 주세요"); if (size.isEmpty()) seen("노란색: 확인이 필요한 칸"); picture("${size}8_틀린목록")
        tap("고칠 것만 보기")
        seen("화살  (5 / 12)"); seen("F7: '힐'이 있어요. 화살은 F1 탭 F6에 있어요."); picture("${size}9_틀린칸")
        // 서로 바뀐 두 칸도 하나씩 눌러 바로 고침 (F6은 힐이 쓰고 있지만 힐도 틀린 칸)
        tap("F6으로 바꾸기"); check(p.stPlace(Stock.ARROW) == "F1 탭 F6")
        seen("힐  (7 / 12)"); seen("F6: '화살'이 있어요. 힐은 F1 탭 F7에 있어요."); tap("F7로 바꾸기"); check(p.placeText(Spot.HEAL) == "F1 탭 F7")
        seen("숫돌  (8 / 12)"); seen("F12: '헤이스트'가 있어요."); tap("안 씀"); tap("저장"); check(p.key(Spot.WHET) == Key.NONE)
        seen("파티 초대  (9 / 12)"); seen("F5: 빈 칸이에요."); tap("안 씀"); tap("저장")
        // 확인이 필요한 것은 그다음
        seen("귀환 주문서  (3 / 12)"); seen("F12: 빈 칸이에요. 다 썼는지 확인해 주세요."); picture("${size}10_확인"); tap("건너뛰기")
        seen("노란 칸 1개를 확인해 주세요")
        // 게임에서 물건을 채워 넣으면 다시 볼 때 표시가 사라짐
        game[1] = "RED ARROW HEAL GREATER SOUL FEATHER TP RET"
        tap("고치기 귀환 주문서"); idle(2500); check(texts().none { it.contains("빈 칸") }) { "${texts()}" }; tap("건너뛰기")
        seen("설정 완료"); tap("완료"); check(!k.isOpen)
    }

    // ---------- 게임 탭이 정말 열렸는지 (Doo 12/29) ----------
    /** 게임의 F1~F3 버튼이 [real] 자리에 있는 화면. 그 자리를 눌러야만 탭이 바뀜 */
    private fun moved(real: Float, stored: Float?, found: Boolean): KeySetup {
        val s = Robolectric.buildService(App.service).create().get(); val p = Prefs(s)
        s.front.packages = { listOf("com.ncsoft.community") }
        (1..3).forEach { app.getSharedPreferences("cfg", 0).edit().remove("kx_F$it").remove("ky_F$it").commit() }
        if (stored != null) p.saveKeyPos((1..3).associate { fKey(it) to (0.9f + it / 100f to stored) })
        val scr = Util.screenSize(s); var tab = 2
        val sh = org.robolectric.Shadows.shadowOf(s as android.accessibilityservice.AccessibilityService)
        return KeySetup(s).apply {
            canLook = { true }; background = { it() }
            locate = { if (found) (1..3).associate { fKey(it) to Hit((0.9f + it / 100f) * scr.x, real * scr.y, 1.0) } else emptyMap() }
            look = {
                for (g in sh.gesturesDispatched) {
                    val b = android.graphics.RectF(); g.description().getStroke(0).path.computeBounds(b, true)
                    if (Math.abs(b.top / scr.y - real) < 0.02f) tab = Math.round(b.left * 100 / scr.x) - 90
                }
                board(tab, good.getValue(tab))
            }
        }
    }

    /** 퍼플 버튼을 옮긴 뒤: 자리를 다시 찾아 눌러서 F3 탭이 열리고, 새 자리를 저장함 */
    @Test fun movedButtonsAreFoundAgain() {
        for (stored in listOf(0.2f, null)) {
            val k = moved(0.6f, stored, true); val p = Prefs(app)
            k.open(); tap("건너뛰기"); idle(5000); tap("F3"); idle(5000)
            check(k.look()!!.tab == 3) { "F3 탭이 안 열림 (저장된 자리 $stored)" }
            check(Math.abs(p.keyPos(Key.F3)!!.second - 0.6f) < 0.01f) { "${p.keyPos(Key.F3)}" }
            check(texts().none { it.contains("안 열렸어요") || it.contains("못 찾았어요") }) { "${texts()}" }
            tap("종료")
        }
    }

    /** 자리를 다시 못 찾으면 조용히 넘어가지 않고 알려 줌. 다시 고르면 안내가 지워짐 */
    @Test fun tellsWhenTabDoesNotOpen() {
        val k = moved(0.6f, 0.2f, false); k.open(); tap("건너뛰기"); idle(5000)
        tap("F3"); idle(8000); seen("게임의 F3 탭이 안 열렸어요")
        tap("F1"); check(texts().none { it.contains("F3 탭이 안 열렸어요") }); tap("종료")
        val n = moved(0.6f, null, false); n.open(); tap("건너뛰기"); idle(5000)
        tap("F3"); idle(8000); seen("퍼플의 F3 버튼을 못 찾았어요"); tap("종료")
    }

    /** 처음 차례로 볼 때도 옮긴 버튼을 다시 찾아 세 탭을 모두 봄 */
    @Test fun scanFindsMovedButtons() {
        val k = moved(0.6f, 0.2f, true); k.open(); idle(15000); seen("키가 모두 맞아요!"); tap("완료")
    }

    /** 항목마다 그림이 있음 (사전 아이콘 64×64) */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun everyItemHasPicture() = KeyItem.values().forEach { i -> itemPic(app, i.pic).let { check(it?.width == 64 && it.height == 64) { "${i.label} 그림 없음" } } }

    @Test fun oneTapFix() {
        val k = looking((good + (2 to "PARTY WHET GREEN WAFER TALK IMP TELE HASTE")).toMutableMap()); val p = Prefs(app)
        k.open(); idle(8000); seen("빨간 칸 1개를 고쳐 주세요"); tap("고칠 것만 보기")
        seen("F12: '헤이스트'가 있어요. 숫돌은 F2 탭 F6에 있어요."); tap("F6으로 바꾸기")
        check(p.placeText(Spot.WHET) == "F2 탭 F6"); seen("설정 완료"); tap("완료")
    }

    @Test fun allRight() {
        val k = looking(good.toMutableMap()); k.open(); idle(8000); seen("키가 모두 맞아요!"); tap("하나씩 보기"); seen("축순  (1 / 12)"); tap("종료")
    }

    /** 퀵슬롯이 안 보이면 예전처럼 하나씩 물음. 보는 중에 닫아도 됨 */
    @Test fun cannotSee() {
        val k = looking(mutableMapOf()); k.open(); idle(20000); seen("축순  (1 / 12)"); seen("현재 설정: F2 탭 F11"); tap("종료")
        k.open(); tap("종료"); idle(5000); check(!k.isOpen)
        k.open(); tap("건너뛰기"); idle(5000); seen("축순  (1 / 12)"); tap("종료")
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
