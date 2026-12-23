package com.devdooooo.hunt

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Alt+G·ATS 글자 버튼은 더 느슨하게 찾음 (Doo 12/23), KEY_ALTG 그림이 들어 있음 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyThresholdTest {
    @Test fun altgIsLooser() {
        check(Key.ALTG.minScore < Key.F8.minScore) { "Alt+G 기준이 F8보다 느슨해야 함" }
        check(Key.ATS.minScore < Key.F8.minScore)
        check(Key.F8.minScore == 0.86)
    }

    @Test fun altgTemplateBundled() {
        val a = RuntimeEnvironment.getApplication().assets
        val n = a.open("tpl/KEY_ALTG.png").use { it.readBytes().size }
        check(n > 100) { "KEY_ALTG.png 가 있어야 함" }
    }

    @Test fun expRecoverTemplateBundled() {
        val a = RuntimeEnvironment.getApplication().assets
        for (f in listOf("exp/exp_recover.png", "tpl/KEY_F10.png", "tpl/KEY_F11.png", "tpl/KEY_F12.png")) {
            val n = a.open(f).use { it.readBytes().size }
            check(n > 100) { "$f 가 있어야 함" }
        }
    }
}
