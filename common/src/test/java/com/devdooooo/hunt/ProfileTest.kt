package com.devdooooo.hunt

import android.app.AlertDialog
import android.content.Context
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 설정 프로필: 저장한 것이 그대로 돌아오고, 남의 설정은 허락한 것만 바뀌고, 되돌리기는 저장 전과 똑같게 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class ProfileTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val cfg get() = ctx.getSharedPreferences("cfg", 0)
    private val secret = setOf("admin", "ettinTele", "liveLog", "liveDay", "liveLast", "running", "lastStop", "lastLevel", "lastUsedAt", "qtyMode4", "emptyBought", "boughtEmpty", "overlayX", "fbOn", "setupStep", "debugLog", "key")

    // 앞 시험이 남긴 '사냥 중' 서비스가 있으면 불러오기가 막힘 (막히는 것이 맞음) → 잠시 치움
    private var left: TapService? = null
    @org.junit.Before fun noService() { left = TapService.instance; TapService.instance = null }
    @org.junit.After fun putBack() { TapService.instance = left }

    /** 모든 항목을 지금과 다른 값으로 */
    private fun changeAll(p: Prefs) = App.profileItems.forEach { i ->
        val v = if (i.get(p) == i.range.last) i.range.last - 1 else i.range.last
        i.set(p, v)
        assertEquals(i.id, v, i.get(p))
    }
    private fun wire(o: JSONObject) = JSONObject(o.toString())   // 서버를 다녀온 것처럼

    @Test fun ids() {
        assertEquals(App.profileItems.size, App.profileItems.map { it.id }.toSet().size)
        val p = Prefs(ctx)
        App.profileItems.forEach { check(it.get(p) in it.range) { "${it.id} 기본값 ${it.get(p)}" } }
        check(App.profileItems.none { it.id in secret })
    }

    @Test fun mineComesBack() {
        val p = Prefs(ctx)
        val s = Spot.values().first { it.isAction }
        p.setPos(s, 0.123f, 0.456f); p.setKey(s, Key.F9); p.saveKeyPos(mapOf(Key.F5 to (0.9f to 0.77f))); p.keyScale = 1.25f; p.vibrate = false
        changeAll(p)
        // 상태 값은 올라가지 않음
        cfg.edit().putStringSet("boughtEmpty", setOf("축순@F1 탭 F6")).commit()
        cfg.edit().putBoolean("admin", true).putBoolean("ettinTele", true).putBoolean("liveLog", true).putBoolean("running", true)
            .putString("lastStop", "비밀").putInt("lastLevel", 49).putInt("overlayX", 7).putInt("setupStep", 3).commit()
        val sh = wire(Profile.shared(p)); val bt = wire(Profile.buttons(ctx))
        for (k in secret) check(!sh.has(k) && !bt.has(k)) { k }
        check(sh.toString().length < 20000 && bt.toString().length < 20000 && sh.length() <= 300 && bt.length() <= 300)
        val saved = Profile.shared(p).toString()
        // 다 바꾼 뒤 불러오기
        App.profileItems.forEach { it.set(p, it.range.first) }
        p.setPos(s, 0.5f, 0.5f); p.setKey(s, Key.F6); p.keyScale = 2f; p.vibrate = true
        val other = Spot.values().last(); p.setPos(other, 0.2f, 0.2f)
        check(Profile.apply(ctx, sh, bt))
        assertEquals(saved, Profile.shared(Prefs(ctx)).toString())
        assertEquals(0.123f, p.fx(s), 0f); assertEquals(0.456f, p.fy(s), 0f); assertEquals(Key.F9, p.key(s))
        assertEquals(0.9f to 0.77f, p.keyPos(Key.F5)); assertEquals(1.25f, p.keyScale, 0f); assertEquals(false, p.vibrate)
        check(!p.isSet(other))   // 저장할 때 없던 위치는 기본으로
        check(cfg.getBoolean("admin", false) && cfg.getInt("overlayX", 0) == 7)
    }

    @Test fun oldReturnHp() {
        cfg.edit().putInt("hpReturn2", 95).commit()
        val p = Prefs(ctx)
        assertEquals(80, p.hpReturn)
        p.hpReturn = 35
        check(Profile.apply(ctx, JSONObject().put("hpReturn", 81), null))
        assertEquals(80, p.hpReturn)
    }

    @Test fun othersKeepMyButtonsAndUndoIsExact() {
        val p = Prefs(ctx)
        val s = Spot.values().first { it.isAction }
        p.setPos(s, 0.3f, 0.3f); p.setKey(s, Key.F8); p.vibrate = false; p.hpReturn = 41
        val before = cfg.all.toMap(); val bt = Profile.buttons(ctx).toString()
        changeAll(p); val theirs = wire(Profile.shared(p))
        cfg.edit().clear().commit(); val e = cfg.edit()
        before.forEach { (k, v) -> when (v) { is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is Float -> e.putFloat(k, v); is String -> e.putString(k, v) } }; e.commit()
        check(Profile.changes(p, theirs).size >= App.profileItems.size - 2)
        check(!Profile.canUndo(ctx)); check(Profile.apply(ctx, theirs, null))
        assertEquals(bt, Profile.buttons(ctx).toString().let { a -> JSONObject(a).apply { JSONObject(bt).let { b -> keys().asSequence().toList().filter { !b.has(it) }.forEach(::remove) } }.toString() })
        assertEquals(0, Profile.changes(Prefs(ctx), theirs).size)
        check(Profile.canUndo(ctx) && Profile.undo(ctx)); assertEquals(before, cfg.all); check(!Profile.canUndo(ctx))
    }

    @Test fun badValuesAreSkipped() {
        val p = Prefs(ctx); val before = cfg.all.toMap()
        val bad = JSONObject("""{"hpReturn":500,"huntLoopMin":"30","maxTurns":1.5,"talkWait":-1,"hpTelePct":null,"attackTele":true,"hpTele":{},"admin":1,"ettinTele":1,"liveLog":1,"없는이름":3,"deathWaitMin":1e99}""")
        assertEquals(0, Profile.changes(p, bad).size)
        val s = Spot.values().first { it.isAction }.name
        val evil = JSONObject("""{"admin":true,"lastStop":"x","x_$s":7,"key_$s":"EVIL","vibrate":"no","kx_F5":"a","tab_$s":9,"set_$s":3}""")
        val mine = Profile.buttons(ctx); evil.keys().forEach { mine.put(it, evil.get(it)) }   // 빠진 이름은 기본값으로 돌아가므로 나머지는 지금 값
        check(Profile.apply(ctx, bad, mine))
        assertEquals(before, cfg.all)
    }

    @Test fun cardIsAboveLicenseAndAsksNothing() {
        val g = SettingsPage(); g.tab(0)
        val c = g.card("설정 프로필"); g.fold(c, "설정 프로필")
        for (t in listOf("프로필 저장", "내 프로필 불러오기", "공유 코드로 불러오기")) check(g.texts(c).contains(t)) { t }
        check(!g.texts(c).contains("되돌리기"))
        g.all(c).filterIsInstance<android.widget.TextView>().first { it.text.toString() == "공유 코드로 불러오기" }.performClick()
        check((org.robolectric.shadows.ShadowDialog.getLatestDialog() as? ThemeWindow)?.isShowing == true)
        val home = c.parent as android.view.ViewGroup
        check(home.indexOfChild(c) == home.indexOfChild(g.card("인증")) - 1)
    }
}
