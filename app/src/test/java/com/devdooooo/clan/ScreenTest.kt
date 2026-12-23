package com.devdooooo.clan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** 설정 화면과 저장·기록을 폰 없이 돌려 봄. 화면 그림은 build/shots 에 남김 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ko-w400dp-h800dp-xhdpi")
class ScreenTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var st: Store

    @Before fun ready() { st = Store(ctx); Server.base = ""; Server.okAt = 0; Server.monthsAt = 0 }

    /** 인증된 군주 기기. 방금 확인한 것으로 해서 인터넷을 쓰지 않음 */
    private fun admin() {
        SystemClock.setCurrentTimeMillis(5_000); Server.okAt = 1; Server.monthsAt = 1
        st.state = "허용"; st.clan = "혈맹"; st.role = "군주"; st.expiry = "20270122"
        st.months = listOf(Month("26/12월 분배", 31, 9530000, 2), Month("26/11월 분배", 29, 6890000, 0), Month("26/10월 분배", 0, 0, 0))
    }
    private fun texts(v: View): String = when (v) { is TextView -> v.text.toString() + "\n"; is ViewGroup -> (0 until v.childCount).joinToString("") { texts(v.getChildAt(it)) }; else -> "" }
    private fun open(name: String): String {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val v = (a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).getChildAt(0)
        v.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED); v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(App.BG); v.draw(this) }
        File("build/shots").apply { mkdirs() }.resolve("$name.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 55, it) }
        return texts(v)
    }

    private fun shot(v: View, name: String) {
        v.jumpDrawablesToCurrentState()
        v.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1500, View.MeasureSpec.AT_MOST)); v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(App.BG); v.draw(this) }
        File("build/shots").apply { mkdirs() }.resolve("$name.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 55, it) }
    }

    @Test fun 허용되지_않으면_코드_창만_뜨고_종료() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertTrue(texts(a.window.decorView).let { "분배금" !in it && "카오개" !in it })
        // 서버에 닿지 않으면 이유를 알리고 [종료]만 있음
        for (i in 0 until 100) { shadowOf(Looper.getMainLooper()).idle(); if (ShadowDialog.getLatestDialog() != null) break; Thread.sleep(50) }
        texts(ShadowDialog.getLatestDialog().window!!.decorView).let { assertTrue(it, "서버에 연결하지 못했어요" in it && "종료" in it && "코드 복사" !in it) }
        st.state = "비허용"; a.needAuth(); shadowOf(Looper.getMainLooper()).idle()
        val d = ShadowDialog.getLatestDialog() as android.app.AlertDialog; val v = d.window!!.decorView
        shot(v, "gate"); val t = texts(v)
        assertTrue(t, "기기 인증이 필요해요" in t && Util.code(ctx) in t && "코드 복사" in t && "종료" in t)
        d.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).performClick(); shadowOf(Looper.getMainLooper()).idle()
        assertTrue(d.isShowing && !a.isFinishing)
        assertFalse(shadowOf(d).isCancelable)
        d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(Looper.getMainLooper()).idle()
        assertTrue(a.isFinishing)
    }

    @Test fun 혈맹이_바뀌면_지급이_꺼짐() {
        admin(); st.picked = setOf("26/12월 분배"); st.payOn = true; st.kaogaOn = true
        st.clan = "혈맹"; assertTrue(st.paying); st.clan = "바람"; assertFalse(st.payOn || st.kaogaOn); assertTrue(st.picked.isEmpty() && st.months.isEmpty())
    }

    @Test fun 메시지는_서버에서_받은_것() {
        assertEquals("", st.words().none); assertEquals(listOf("당신에게", "주었습니다"), st.giveList())
        st.wordJson = """{"paid":"","none":"아니에요","give":"가, 나 "}"""
        assertEquals("", st.words().paid); assertEquals("아니에요", st.words().none); assertEquals(listOf("가", "나"), st.giveList())
    }

    @Test fun 관리자_화면() {
        admin(); st.picked = setOf("26/12월 분배"); st.payOn = true; st.alertsOn = true
        st.alerts = listOf(Alert("1", true, "8시 보탐 대기입니다", true, 20, 30, 0), Alert("2", false, "혈맹 창고 정리해 주세요", false, 0, 0, 60))
        val t = open("admin")
        assertTrue(t, "26/12월  ·  남은 31명 · 9,530,000" in t && "모두 지급" in t && "@8시 보탐 대기입니다" in t && "60분마다" in t && "혈맹 · 군주 · 2027.01.22까지" in t && "26/12월" in t.substringBefore("카오개") && "홍길동님 12월 고생 많으셨습니다" in t && "[이름]" !in t && "{" !in t)
    }

    /** 알림 추가 창을 띄워 두 모양(정한 시각, 몇 분마다)을 그림 */
    private fun dialog(a: MainActivity, name: String, press: (View) -> Unit): String {
        press(a.window.decorView); shadowOf(Looper.getMainLooper()).idle()
        val v = ShadowDialog.getLatestDialog().window!!.decorView
        fun draw(n: String) = shot(v, n)
        draw(name + "_daily"); val t = texts(v)
        find(v, "매일 정한 시각")!!.performClick(); draw(name + "_every")
        return t + texts(v)
    }
    private fun find(v: View, s: String): View? = when (v) { is TextView -> v.takeIf { it.text.contains(s) }; is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it), s) }; else -> null }

    @Test fun 알림_추가_창() {
        admin()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val t = dialog(a, "alert") { find(it, "+ 추가")!!.performClick() }
        assertTrue(t, "알림 추가" in t && "매일 정한 시각" in t && "몇 분마다" in t && "분마다" in t)
    }

    @Test fun 허용이_아니면_분배금은_꺼짐() {
        admin(); st.picked = setOf("26/12월 분배"); st.payOn = true
        assertTrue(st.paying); for (s in listOf("비허용", "만료", "")) { st.state = s; assertFalse(st.paying) }
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    @Test fun 문구_고치기_창() {
        admin()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        var saved: String? = "아직"
        val d = WordEditor(a).show(Word.PAID, "[이름]님 [몇월] 고생 많으셨습니다", true) { saved = it }; val v = d.window!!.decorView
        fun on() = all(v).filterIsInstance<android.widget.RadioButton>().map { it.isChecked }
        assertEquals(listOf(true, false, false, false), on()); shot(v, "word_pick"); assertTrue(texts(v), "홍길동님 12월 고생 많으셨습니다" in texts(v) && "기본으로" in texts(v)); assertFalse(texts(v).contains('[') || texts(v).contains('{'))
        find(v, "직접 쓰기")!!.performClick()
        assertEquals(listOf(false, false, false, true), on())
        val e = all(v).filterIsInstance<ChipEdit>().single()
        assertEquals("[이름]님 [몇월] 고생 많으셨습니다", e.text.toString())
        // 이름표 끝에서 한 글자 지우면 통째로 지워짐
        e.text.delete(3, 4); assertEquals("님 [몇월] 고생 많으셨습니다", e.text.toString())
        e.setSelection(0); find(v, "+ 이름")!!.performClick(); assertEquals("[이름]님 [몇월] 고생 많으셨습니다", e.text.toString())
        e.setSelection(2); assertEquals(4, e.selectionStart)   // 이름표 가운데로 커서가 못 들어감
        e.setSelection(e.length()); e.append(" "); find(v, "+ 금액")!!.performClick()
        assertTrue(texts(v), "홍길동님 12월 고생 많으셨습니다 1,050,000" in texts(v)); shot(v, "word_own")
        d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(Looper.getMainLooper()).idle()
        assertEquals("[이름]님 [몇월] 고생 많으셨습니다 [금액]", saved)
    }

    @Test fun 교환은_아직_잠겨_있음() { assertFalse(TradeScreen.READY); assertNull(TradeScreen.ui(Robolectric.buildService(TapService::class.java).get())) }

    @Test fun 기본값은_모두_꺼짐() { assertFalse(st.payOn || st.kaogaOn || st.alertsOn || st.giveOn) }

    @Test fun 끝나지_않은_지급이_남음() {
        st.put("id1", "가람", "분배금"); assertFalse(Store(ctx).unfinished()!!.getBoolean("armed"))
        st.armed(); assertTrue(Store(ctx).unfinished()!!.getBoolean("armed")); st.clear(); assertNull(st.unfinished())
    }

    @Test fun 인터넷이_없으면_모아_둠() {
        val n = Outbox.size(ctx)
        Outbox.log(ctx, "", "후원", "저장", "글"); Outbox.add(ctx, JSONObject().put("op", "finish").put("id", "x"))
        assertEquals(n + 2, Outbox.size(ctx)); assertTrue(File(ctx.filesDir, "outbox.json").readText().contains("finish"))
    }

    @Test fun 기기코드와_서버_주소() {
        assertTrue(Regex("CLAN-[A-Z0-9]{4}-[A-Z0-9]{4}").matches(Util.code(ctx))); assertTrue(Regex("[a-f0-9]{64}").matches(Util.key(ctx)))
        assertTrue(Server.valid("https://script.google.com/macros/s/AKf_x-1/exec")); assertFalse(Server.valid("https://example.com/macros/s/a/exec")); assertFalse(Server.valid("")); assertFalse(Server.valid("http://script.google.com/macros/s/a/exec"))
    }
}
