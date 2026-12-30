package com.devdooooo.hunt

import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 예전 화살 종류 설정은 무시하고 은 화살만 구매 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class SilverArrowTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val cfg get() = ctx.getSharedPreferences("cfg", 0)

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun oldSettingIsHidden() {
        check(cfg.edit().putBoolean("silverArrow", false).commit())
        val g = SettingsPage()
        g.tab(2)
        g.openHunt("사냥 준비")
        val c = g.card("마을 정리")
        check(g.texts(c).none { it.contains("화살") }) { "${g.texts(c)}" }
        val sw = g.huntSwitch(c, "마을 정리")
        if (!sw.isChecked) sw.performClick()
        g.openHunt("마을 정리")
        val texts = g.texts(c)
        check(texts.containsAll(listOf("와퍼", "개", "구매", "ⓘ"))) { "$texts" }
        val field = g.all(c).filterIsInstance<android.widget.EditText>()
            .single { it.contentDescription == "와퍼 구매 개수" }
        check(field.text.toString() == Prefs(ctx).buyWaferCnt.toString())
        check(g.all(c).any { it.contentDescription == "마을 정리 설명" })
        check(texts.none { it.contains("화살") }) { "$texts" }
        check(huntViews(c).none { it.contentDescription?.contains("화살") == true })
    }

    @Test fun silverArrowIsNotShared() {
        check(App.profileItems.none { it.id == "silverArrow" })
    }

    @Test fun oldProfileIsAccepted() {
        val left = TapService.instance
        TapService.instance = null
        try {
            val p = Prefs(ctx)
            p.arrowMin = 5000
            val shared = JSONObject().put("silverArrow", 0).put("arrowMin", 6000)
            val changes = Profile.changes(p, shared)
            check(changes.size == 1)
            check(changes.none { it.toString().contains("은 화살") })
            check(Profile.apply(ctx, shared, null))
            check(Prefs(ctx).arrowMin == 6000)
            check(Profile.changes(Prefs(ctx), shared).isEmpty())
        } finally {
            TapService.instance = left
        }
    }
}
