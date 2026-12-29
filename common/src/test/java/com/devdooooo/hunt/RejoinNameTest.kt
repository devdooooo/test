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
        for (m in listOf(RejoinCheck.NO_NAME, RejoinCheck.UNREADABLE, RejoinCheck.DIFFERENT)) check(secret !in m)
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
