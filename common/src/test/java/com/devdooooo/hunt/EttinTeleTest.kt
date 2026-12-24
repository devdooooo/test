package com.devdooooo.hunt

import android.content.Context
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 에틴이 보이면 텔레포트 (연속 두 번 · 텔레포트 전 화면은 버림 · 너무 잦으면 쉼 · 관리자만) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EttinTeleTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()

    @Test fun twiceInARow() {
        val w = EttinWatch()
        check(!w.feed(10_000, .97f, 0, true) && w.feed(11_000, .96f, 0, true))
        val v = EttinWatch()
        check(!v.feed(10_000, .97f, 0, true) && !v.feed(11_000, .94f, 0, true) && !v.feed(12_000, .97f, 0, true) && v.feed(13_000, .97f, 0, true))
    }

    @Test fun oldPictureIgnored() {
        val w = EttinWatch()
        w.feed(10_000, .97f, 0, true)
        check(!w.feed(11_000, .99f, 10_500, true))    // 텔레포트 직후 화면
        check(!w.feed(11_800, .99f, 10_500, true) && w.feed(12_600, .99f, 10_500, true))   // 옮긴 곳에서 새로 두 번
        val v = EttinWatch()
        check(!v.feed(1_000, .99f, 0, false) && !v.feed(2_000, .99f, 0, false) && v.feed(3_000, .99f, 0, true))   // 누를 수 있게 되면 바로
    }

    @Test fun restsWhenTooOften() {
        val w = EttinWatch(); var n = 0; var t = 10_000L
        while (t < 65_000) { if (w.feed(t, .99f, 0, true)) n++; t += 1000 }
        check(n == 5) { "$n" }
        while (t < 90_000) { if (w.feed(t, .99f, 0, true)) n++; t += 1000 }
        check(n > 5)
    }

    @Test fun offAndAdminOnly() {
        val p = Prefs(app); check(!p.ettinTele)
        val label = "에틴이 보이면 텔레포트 (시험 중)"
        val pg = SettingsPage(); pg.tab(2)
        check(pg.texts(pg.card("위험할 때 텔레포트")).none { it == label })
        check(app.assets.open("model/monster.onnx").use { it.readBytes() }.size > 1_000_000)
        p.ettinTele = true   // 관리자가 아니면 켜져 있어도 아무것도 안 함
        val e = EttinTele(app, p); check((1..5).all { e.check(it * 2000L, 0, true, true) == null })
    }
}
