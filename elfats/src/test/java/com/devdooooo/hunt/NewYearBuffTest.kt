package com.devdooooo.hunt

import android.widget.Switch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NewYearBuffTest {
    private fun eventSwitch(): Switch {
        val g = SettingsPage()
        g.tab(5)
        val c = g.card("이벤트")
        return g.all(c).filterIsInstance<Switch>()
            .first { it.text.toString() == "새해 버프" }
    }

    @Test
    fun defaultOff() {
        assertFalse(eventSwitch().isChecked)
    }

    @Test
    fun eventSwitchPersists() {
        val first = eventSwitch()
        assertFalse(first.isChecked)
        first.performClick()
        assertTrue(eventSwitch().isChecked)
        eventSwitch().performClick()
        assertFalse(eventSwitch().isChecked)
    }

    @Test
    fun newYearTemplatesExist() {
        val assets = RuntimeEnvironment.getApplication().assets
        val files = assets.list("tpl").orEmpty().toSet()
        val name = "TALK_GIRAN"
        assertTrue(
            "assets/tpl에 $name 그림이 없음",
            files.any { it.equals("$name.png", ignoreCase = true) }
        )
    }
}
