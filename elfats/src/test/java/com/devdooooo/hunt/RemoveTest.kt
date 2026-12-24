package com.devdooooo.hunt

import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 커스에 걸리면 '텔레포트 후 리무브' 또는 '귀환' (Doo 12/24) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-port-xxhdpi")
class RemoveTest {
    private val app get() = RuntimeEnvironment.getApplication()

    /** 고른 방식이 저장되고, 리무브 키가 없으면 키를 정하라고 알려 줌 */
    @Test fun choiceAndMissingKey() {
        val g = SettingsPage(); g.tab(2); val p = Prefs(app); val c = g.card("디버프"); g.fold(c, "디버프")
        fun warned() = g.texts(c).any { it.contains("리무브 키가 없어서") }
        check(p.debuffMode == 0 && g.texts(c).contains("✓ 귀환") && !warned())
        g.tap(c, "텔레포트 후 리무브"); check(p.debuffMode == 1 && warned())
        g.tab(1); val k = g.card("퍼플 버튼"); g.fold(k, "리무브 키"); g.tap(k, "F10"); check(p.key(Spot.DEBUFF_FIX) == Key.F10)
        g.tab(2); check(!warned())
        g.tap(c, "귀환"); check(p.debuffMode == 0 && !warned())
    }

    /** 예전 '디버프 해제'에 정해 둔 키와 방식이 그대로 이어짐 */
    @Test fun oldKeyStays() {
        app.getSharedPreferences("cfg", 0).edit().putString("key_DEBUFF_FIX", "F9").putInt("debuffMode", 1).commit()
        val p = Prefs(app); check(p.key(Spot.DEBUFF_FIX) == Key.F9 && p.debuffMode == 1 && Spot.DEBUFF_FIX.label == "리무브" && KeyItem.DEBUFF.label == "리무브")
    }

    /** 안 풀리면 3번까지 다시 누르고, 한 번 안 보인 것만으로는 풀렸다고 하지 않음 */
    @Test fun pressAgainUntilGone() = runBlocking {
        fun run(vararg see: String?): Pair<String?, Int> { var n = 0; val s = see.iterator(); return runBlocking { Debuff.remove({ n++ }) { s.next() } } to n }
        check(run(null, null) == null to 1)
        check(run("커스", null, null) == null to 2)
        check(run(null, "커스", null, null) == null to 2)
        check(run("커스", "커스", "커스") == "커스" to 3)
    }
}
