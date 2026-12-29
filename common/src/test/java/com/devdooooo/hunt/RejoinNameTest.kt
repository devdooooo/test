package com.devdooooo.hunt

import android.graphics.Bitmap
import android.widget.EditText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/** 재접속할 캐릭터 이름은 이 기기의 백업되지 않는 폴더에만 있어야 한다 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class RejoinNameTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val secret = "시험이름7"

    @Test fun nameStaysOnDevice() {
        val p = Prefs(ctx)
        RejoinName.set(ctx, " $secret ")
        assertEquals(secret, RejoinName.get(ctx))
        assertEquals(File(ctx.noBackupFilesDir, "rejoin_name").readText(), secret)
        check(secret !in ctx.getSharedPreferences("cfg", 0).all.toString()) { "설정 파일에 남음" }
        check(secret !in Profile.shared(p).toString() && secret !in Profile.buttons(ctx).toString()) { "공유 코드에 남음" }
        check(secret !in LogUpload.text(ctx)) { "보내는 로그에 남음" }
        for (m in listOf(RejoinCheck.NO_NAME, RejoinCheck.NOT_OPEN, RejoinCheck.DIFFERENT)) check(secret !in m)
        check(ShadowLog.getLogs().none { it.msg.orEmpty().contains(secret) })
        val copies = ctx.dataDir.walkTopDown().filter { it.isFile && secret in runCatching { it.readText() }.getOrDefault("") }.toList()
        assertEquals(listOf("rejoin_name"), copies.map { it.name })
        RejoinName.set(ctx, "")
        assertEquals("", RejoinName.get(ctx))
        check(!File(ctx.noBackupFilesDir, "rejoin_name").exists())
    }

    @Test fun typedInSettings() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        fun all(v: android.view.View): List<android.view.View> = listOf(v) +
            if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        val c = android.widget.LinearLayout(a)
        val m = SettingsActivity::class.java.getDeclaredMethod("rejoinRows", android.widget.LinearLayout::class.java)
        m.isAccessible = true; m.invoke(a, c)
        val sw = all(c).filterIsInstance<android.widget.Switch>().single()
        check(!sw.isChecked); sw.performClick(); check(Prefs(a).rejoinOn); sw.performClick(); check(!Prefs(a).rejoinOn)
        all(c).filterIsInstance<EditText>().single().setText(secret)
        assertEquals(secret, RejoinName.get(a))
        RejoinName.set(a, "")
    }

    // ---------- 이름을 그림으로 찾기 (Doo 12/29) ----------
    private val bold get() = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 700, false)
    /** [shown]을 어두운 목록에 그린 화면에서 [ink] 자리만 잘라 비교. [bg], [fg]는 바탕과 글자 밝기 */
    private fun differs(typed: String, shown: String, bg: Int = 17, fg: Int = 255, size: Float = 32f): Double {
        val a = RejoinName.ink(typed, size, bold)!!; val b = RejoinName.ink(shown, size, bold)!!; val side = 14
        val pw = a.w + side * 2
        val part = ByteArray(pw * a.h) { bg.toByte() }
        for (y in 0 until minOf(a.h, b.h)) for (x in 0 until minOf(a.w + side, b.w))
            part[y * pw + side + x] = (bg + (b.v[y * b.w + x].toInt() and 255) * (fg - bg) / 255).toByte()
        return RejoinName.difference(part, a, side)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun pictureTellsNamesApart() {
        for (name in listOf("CASTLE78", "Abc123", "Hunter0")) for ((bg, fg) in listOf(17 to 255, 30 to 230)) for (size in listOf(32f, 48f))
            check(differs(name, name, bg, fg, size) <= RejoinName.SAME) { "$bg $fg $size ${differs(name, name, bg, fg, size)}" }
        // 한 글자만 다르거나, 더 길거나, 이름이 없는 곳
        for ((typed, shown) in listOf("CASTLE8" to "CASTLE3", "CASTLE8" to "CASTLE6", "CASTLE8" to "CASTLEB", "CASTLE0" to "CASTLEO",
            "CASTLE8" to "CASTLE88", "CASTLE" to "CASTLE8", "Hunter1" to "Hunterl"))
            check(differs(typed, shown) > RejoinName.SAME) { "$typed 와 $shown 을 구분 못 함 ${differs(typed, shown)}" }
        val ink = RejoinName.ink("CASTLE8", 32f, bold)!!
        check(RejoinName.difference(ByteArray((ink.w + 28) * ink.h) { 17 }, ink, 14) > 1)
        assertEquals(null, RejoinName.ink("", 32f, bold))
        assertEquals("가나8층", RejoinName.norm(" 가나 8층\n"))
    }

    /** 태블릿에서 잰 위치 (12/29): 이름 아래 게임 화면의 단축칸까지 맞아야 누른다 */
    @Test fun pressesOnlyGameScreenUnderName() {
        val name = android.graphics.Rect(1014, 225, 1157, 259)
        fun picture(score: Double, x: Int, y: Int) = RejoinCard(score, x, y, 360)
        fun press(vararg c: RejoinCard) = RejoinName.cards(listOf(name), c.toList(), 2.0, 876).single().hit
        assertEquals(RejoinPlan.Hit(1400f, 594f), press(picture(0.98, 700, 297)))
        assertEquals(null, press())                              // 꺼져 있는 캐릭터
        assertEquals(null, press(picture(0.80, 700, 297)))       // 단축칸이 다름
        assertEquals(null, press(picture(0.98, 700, 700)))       // 다른 카드의 게임 화면
        assertEquals(null, press(picture(0.98, 100, 297)))
        assertEquals(RejoinPlan.Hit(1400f, 594f), press(picture(0.98, 700, 297), picture(0.99, 700, 700)))
    }

    @Test fun noPictureWhileNamesAreVisible() {
        val s = Robolectric.buildService(App.service).create().get()
        val old = TapService.instance
        try {
            TapService.instance = s
            CaptureService.bmp = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888); CaptureService.bmpW = 200
            s.checkingRejoin = true
            DLog.init(ctx)
            val before = DLog.files().count { it.name.endsWith(".jpg") }
            DLog.shot("rejoin_test", force = true, always = true)
            val done = java.util.concurrent.CountDownLatch(1)
            DLog.afterWrite { done.countDown() }; done.await(5, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(before, DLog.files().count { it.name.endsWith(".jpg") })
        } finally {
            CaptureService.bmp = null; TapService.instance = old
        }
    }
}
