package com.devdooooo.hunt

import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class UpdateCheckTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("update", 0)
    private val cur get() = Updater.currentCode(app)
    private val newer get() = cur + 100L
    private val calls = CopyOnWriteArrayList<String>()
    private val pages = mutableListOf<SettingsPage>()
    private lateinit var originalRead: (String) -> String
    private var originalName: String? = null

    @Volatile private var response: (String) -> String = { throw IOException() }

    @Before fun prepare() {
        originalRead = Updater.readText
        originalName = Updater.latestName
        Updater.latestName = null
        prefs.edit().clear().commit()
        Updater.readText = { address ->
            calls.add(address)
            response(address)
        }
    }

    @After fun restore() {
        try {
            pages.forEach { g ->
                waitFor { !busy(g) }
                if (!g.a.isFinishing && !g.a.isDestroyed) g.a.finish()
            }
            idle()
        } finally {
            Updater.readText = originalRead
            Updater.latestName = originalName
            prefs.edit().clear().commit()
        }
    }

    private fun idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    /** 확인 스레드와 화면 반영을 짧게 기다림 */
    private fun waitFor(done: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        do {
            idle()
            if (done()) return
            Thread.sleep(10)
        } while (System.nanoTime() < end)
        idle()
        check(done()) { "버전 확인 시간 초과 · ${calls}" }
    }

    private fun field(g: SettingsPage, name: String): Any? {
        var type: Class<*>? = g.a.javaClass
        while (type != null) {
            val current = type
            val f = runCatching { current.getDeclaredField(name) }.getOrNull()
            if (f != null) {
                f.isAccessible = true
                return f.get(g.a)
            }
            type = current.superclass
        }
        error("설정 화면에 ${name} 필드가 없음")
    }

    private fun busy(g: SettingsPage) = field(g, "updating") as Boolean
    private fun version(g: SettingsPage) = field(g, "updateBtn") as TextView
    private fun checkButton(g: SettingsPage) = field(g, "checkBtn") as TextView

    private fun open(): SettingsPage {
        val g = SettingsPage(skipUpdate = false)
        pages.add(g)
        idle()
        return g
    }

    private fun openAndWait(): SettingsPage {
        val g = open()
        waitFor { !busy(g) }
        return g
    }

    private fun lastAt(time: Long) {
        prefs.edit().putLong("lastAutoCheck", time).commit()
    }

    private fun saved(code: Long, name: String = "9.8.7") {
        prefs.edit().putLong("latestCode", code).putString("latestName", name).commit()
    }

    private fun body(code: Long, name: String = "9.8.7") =
        "<p>version=${name}\nversionCode=${code}</p>"

    private fun manual(g: SettingsPage) {
        check(checkButton(g).performClick())
        waitFor { !busy(g) }
        check(checkButton(g).text.toString() == "버전 확인")
    }

    @Test fun pageReadsReleaseBodyOnly() {
        val header = """<svg version="1.1"></svg><title>v0.65.0</title>"""
        check(Updater.parseRelease(header) == null)
        check(Updater.parseRelease("<title>v0.89</title>") == null)
        check(Updater.parseRelease("version=0.65.0") == null)
        val html = header + body(219L, "0.65.0") + body(219L, "0.65.0")
        val release = checkNotNull(Updater.parseRelease(html))
        check(release.code == 219L)
        check(release.name == "0.65.0")
        check(Updater.parseRelease("versionCode=219")?.name == null)
        check(Updater.parseRelease("versionCode=219.1") == null)
        check(Updater.parseRelease("versionCode=0") == null)
        check(Updater.parseRelease("versionCode=999999999999999999999") == null)
    }

    @Test fun oldNameOnlyInApi() {
        check(Updater.parseRelease("v0.89", api = true)?.code == 89L)
        check(Updater.parseRelease("v0.65.0", api = true) == null)
        check(Updater.parseRelease("v0.89") == null)
    }

    @Test fun pageSuccessDoesNotUseApi() {
        response = { body(219L, "0.65.0") }
        check(Updater.latestCode() == 219L)
        check(Updater.latestName == "0.65.0")
        check(calls.toList() == listOf(Updater.PAGE))
    }

    @Test fun pageFailureUsesApi() {
        response = { address ->
            if (address == Updater.PAGE) throw IOException()
            """{"body":"version=0.65.0\nversionCode=219","name":"v0.65.0"}"""
        }
        check(Updater.latestCode() == 219L)
        check(Updater.latestName == "0.65.0")
        check(calls.toList() == listOf(Updater.PAGE, Updater.API))
    }

    @Test fun missingPageVersionUsesApi() {
        response = { address ->
            if (address == Updater.PAGE) "<title>v0.65.0</title>"
            else """{"body":"","name":"v0.89"}"""
        }
        check(Updater.latestCode() == 89L)
        check(Updater.latestName == null)
        check(calls.toList() == listOf(Updater.PAGE, Updater.API))
    }

    @Test fun bothFail() {
        response = { throw IOException() }
        check(Updater.latestCode() == null)
        check(calls.toList() == listOf(Updater.PAGE, Updater.API))
    }

    @Test fun malformedApiReturnsNull() {
        response = { address ->
            if (address == Updater.PAGE) "<html></html>" else "{"
        }
        check(Updater.latestCode() == null)
        check(calls.size == 2)
    }

    @Test fun noCheckAfter59Minutes() {
        lastAt(System.currentTimeMillis() - 59 * 60_000L)
        val g = openAndWait()
        check(calls.isEmpty())
        check(version(g).text.toString() == "현재 버전 v${Updater.currentName(app)}")
    }

    @Test fun checkAfter61Minutes() {
        lastAt(System.currentTimeMillis() - 61 * 60_000L)
        response = { body(newer) }
        val g = openAndWait()
        check(calls.toList() == listOf(Updater.PAGE))
        check(prefs.getLong("latestCode", 0L) == newer)
        check(prefs.getString("latestName", null) == "9.8.7")
        check(version(g).text.toString() == "⬆ v9.8.7 업데이트")
    }

    @Test fun checkWhenClockMovesBack() {
        lastAt(System.currentTimeMillis() + 60 * 60_000L)
        response = { body(newer) }
        openAndWait()
        check(calls.toList() == listOf(Updater.PAGE))
        check(prefs.getLong("lastAutoCheck", 0L) <= System.currentTimeMillis())
    }

    @Test fun reopeningDoesNotCheckAgain() {
        response = { body(newer) }
        val first = openAndWait()
        check(calls.size == 1)
        val last = prefs.getLong("lastAutoCheck", 0L)
        check(last > 0L)
        first.a.finish()
        idle()
        Updater.latestName = null
        val second = openAndWait()
        check(calls.size == 1)
        check(prefs.getLong("lastAutoCheck", 0L) == last)
        check(version(second).text.toString() == "⬆ v9.8.7 업데이트")
        check(field(second, "newCode") == newer)
    }

    @Test fun autoFailureWaitsAnHour() {
        response = { throw IOException() }
        val first = openAndWait()
        check(calls.toList() == listOf(Updater.PAGE, Updater.API))
        check(prefs.getLong("lastAutoCheck", 0L) > 0L)
        check(!version(first).text.contains("확인 실패"))
        check(version(first).text.startsWith("현재 버전"))
        openAndWait()
        check(calls.size == 2)
        lastAt(System.currentTimeMillis() - 59 * 60_000L)
        openAndWait()
        check(calls.size == 2)
        lastAt(System.currentTimeMillis() - 61 * 60_000L)
        openAndWait()
        check(calls.size == 4)
    }

    @Test fun cachedNewVersionKeepsRedButton() {
        lastAt(System.currentTimeMillis())
        saved(newer)
        val g = openAndWait()
        check(calls.isEmpty())
        check(version(g).text.toString() == "⬆ v9.8.7 업데이트")
        check(version(g).currentTextColor == Color.WHITE)
        check(field(g, "newCode") == newer)
    }

    @Test fun cachedCurrentVersion() {
        check(cur > 0L)
        lastAt(System.currentTimeMillis())
        saved(cur)
        val g = openAndWait()
        check(calls.isEmpty())
        check(version(g).text.toString() == "✓ 최신 버전 v${Updater.currentName(app)}")
        check(field(g, "newCode") == 0L)
    }

    @Test fun autoFailurePreservesNewVersion() {
        saved(newer)
        response = { throw IOException() }
        val g = openAndWait()
        check(calls.size == 2)
        check(version(g).text.toString() == "⬆ v9.8.7 업데이트")
        check(!version(g).text.contains("확인 실패"))
        check(field(g, "newCode") == newer)
        check(prefs.getLong("latestCode", 0L) == newer)
        check(prefs.getString("latestName", null) == "9.8.7")
    }

    @Test fun manualCheckCurrentVersion() {
        check(cur > 0L)
        val before = System.currentTimeMillis() - 30 * 60_000L
        lastAt(before)
        response = { body(cur, "1.2.3") }
        val g = openAndWait()
        manual(g)
        check(calls.toList() == listOf(Updater.PAGE))
        check(version(g).text.toString() == "✓ 최신 버전 v${Updater.currentName(app)}")
        check(field(g, "newCode") == 0L)
        check(prefs.getLong("lastAutoCheck", 0L) > before)
        check(prefs.getLong("latestCode", 0L) == cur)
        openAndWait()
        check(calls.size == 1)
    }

    @Test fun manualCheckNewVersionDoesNotInstall() {
        lastAt(System.currentTimeMillis())
        response = { body(newer) }
        val g = openAndWait()
        manual(g)
        check(calls.toList() == listOf(Updater.PAGE))
        check(version(g).text.toString() == "⬆ v9.8.7 업데이트")
        check(field(g, "newCode") == newer)
        check(field(g, "installAt") == 0L)
        check(Shadows.shadowOf(g.a).nextStartedActivity == null)
    }

    @Test fun manualFailureKeepsPreviousResult() {
        val before = System.currentTimeMillis() - 20 * 60_000L
        lastAt(before)
        saved(newer)
        response = { throw IOException() }
        val g = openAndWait()
        manual(g)
        check(calls.toList() == listOf(Updater.PAGE, Updater.API))
        check(version(g).text.toString() == "⬆ v9.8.7 업데이트")
        check(!version(g).text.contains("확인 실패"))
        check(prefs.getLong("lastAutoCheck", 0L) == before)
        check(field(g, "newCode") == newer)
    }

    @Test fun versionButtonWithoutNewVersionOnlyChecks() {
        lastAt(System.currentTimeMillis())
        response = { body(newer) }
        val g = openAndWait()
        check(version(g).performClick())
        waitFor { !busy(g) }
        check(calls.toList() == listOf(Updater.PAGE))
        check(field(g, "newCode") == newer)
        check(field(g, "installAt") == 0L)
        check(Shadows.shadowOf(g.a).nextStartedActivity == null)
        check(checkButton(g).text.toString() == "버전 확인")
    }

    @Test fun manualCheckShowsProgressAndBlocksDuplicateClicks() {
        lastAt(System.currentTimeMillis())
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        response = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            body(newer)
        }
        val g = openAndWait()
        try {
            check(checkButton(g).performClick())
            check(entered.await(3, TimeUnit.SECONDS))
            check(checkButton(g).text.toString() == "확인 중…")
            checkButton(g).performClick()
            version(g).performClick()
            check(calls.size == 1)
        } finally {
            release.countDown()
        }
        waitFor { !busy(g) }
        check(checkButton(g).text.toString() == "버전 확인")
        check(calls.size == 1)
    }

    @Test fun resultSavedAfterScreenCloses() {
        lastAt(System.currentTimeMillis())
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        response = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            body(newer)
        }
        val g = openAndWait()
        val oldText = version(g).text.toString()
        try {
            checkButton(g).performClick()
            check(entered.await(3, TimeUnit.SECONDS))
            g.a.finish()
        } finally {
            release.countDown()
        }
        waitFor { !busy(g) }
        check(prefs.getLong("latestCode", 0L) == newer)
        check(version(g).text.toString() == oldText)
        val next = openAndWait()
        check(version(next).text.toString() == "⬆ v9.8.7 업데이트")
        check(calls.size == 1)
    }

    @Test fun newScreenReceivesPendingAutoResult() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        response = {
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            body(newer)
        }
        val first = open()
        val second: SettingsPage
        try {
            check(entered.await(3, TimeUnit.SECONDS))
            first.a.finish()
            second = open()
            check(calls.size == 1)
        } finally {
            release.countDown()
        }
        waitFor { !busy(first) && field(second, "newCode") == newer }
        check(version(second).text.toString() == "⬆ v9.8.7 업데이트")
        check(calls.size == 1)
    }

    @Test fun checkButtonFitsOneLine() {
        lastAt(System.currentTimeMillis())
        val g = openAndWait()
        val button = checkButton(g)
        val main = version(g)
        val row = button.parent as LinearLayout
        check(main.parent === row)
        check(row.orientation == LinearLayout.HORIZONTAL)
        check(row.indexOfChild(button) == row.indexOfChild(main) + 1)
        check((main.layoutParams as LinearLayout.LayoutParams).weight == 1f)
        check(button.contentDescription == "버전 확인")
        check(button.maxLines == 1)

        // 좁은 카드에서 큰 글자로 직접 배치
        val density = app.resources.displayMetrics.density
        button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 13f * density * 1.5f)
        main.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 14.5f * density * 1.5f)
        val width = (260 * density).toInt()
        for (label in listOf("버전 확인", "확인 중…")) {
            button.text = label
            row.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            row.layout(0, 0, width, row.measuredHeight)
            check(button.lineCount == 1)
            check(button.layout.getLineEnd(0) == label.length)
            check(button.layout.getLineWidth(0) <= button.width - button.paddingLeft - button.paddingRight + 1)
            check(button.height == main.height)
            check(main.width > 0)
            check(button.right <= width)
        }
    }
}
