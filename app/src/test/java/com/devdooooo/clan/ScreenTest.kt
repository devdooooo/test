package com.devdooooo.clan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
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

    @Before fun ready() { st = Store(ctx) }

    private fun admin() {
        st.state = "허용"; st.admin = true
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

    @Test fun 처음_화면() { val t = open("first"); assertTrue("서버 주소를 넣어 주세요" in t && "처음 설정" in t && "아직 지급하지 않아요" in t) }

    @Test fun 관리자_화면() {
        admin(); st.picked = setOf("26/12월 분배"); st.payOn = true; st.alertsOn = true
        st.alerts = listOf(Alert("1", true, "8시 보탐 대기입니다", true, 20, 30, 0), Alert("2", false, "혈맹 창고 정리해 주세요", false, 0, 0, 60))
        val t = open("admin")
        assertTrue(t, "26/12월  ·  남은 31명 · 9,530,000" in t && "모두 지급" in t && "@8시 보탐 대기입니다" in t && "60분마다" in t)
    }

    /** 알림 추가 창을 띄워 두 모양(정한 시각, 몇 분마다)을 그림 */
    private fun dialog(a: MainActivity, name: String, press: (View) -> Unit): String {
        press(a.window.decorView); shadowOf(Looper.getMainLooper()).idle()
        val v = ShadowDialog.getLatestDialog().window!!.decorView
        fun draw(n: String) {
            v.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1500, View.MeasureSpec.AT_MOST)); v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            Canvas(b).apply { drawColor(App.BG); v.draw(this) }
            File("build/shots").apply { mkdirs() }.resolve("$n.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 55, it) }
        }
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

    @Test fun 관리자가_아니면_분배금은_꺼짐() {
        admin(); st.picked = setOf("26/12월 분배"); st.payOn = true
        assertTrue(st.paying); st.admin = false; assertFalse(st.paying); st.admin = true; st.state = "차단"; assertFalse(st.paying)
    }

    @Test fun 교환은_아직_잠겨_있음() { assertFalse(TradeScreen.READY); assertNull(TradeScreen.ui(Robolectric.buildService(TapService::class.java).get())) }

    @Test fun 기본값은_모두_꺼짐() { assertFalse(st.replyNone || st.payOn || st.kaogaOn || st.alertsOn || st.giveOn) }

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
        assertEquals("https://script.google.com/macros/s/AKf_x-1/exec", Server.pick("주소: https://script.google.com/macros/s/AKf_x-1/exec 입니다"))
        assertNull(Server.pick("https://example.com/macros/s/a/exec")); assertFalse(Server.valid("http://script.google.com/macros/s/a/exec"))
    }
}
