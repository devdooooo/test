package com.devdooooo.hunt

import org.junit.After
import org.junit.Test

/** [키보드로 누르기]: 연결돼 있으면 키보드로, 아니면 예전처럼 퍼플 버튼 터치 (Doo 12/25) */
class KeyboardTest : BarTestBase() {
    private class Fake(override var connected: Boolean, val answer: Sent = Sent.OK) : KeySender {
        val got = ArrayList<Key>()
        override suspend fun send(k: Key): Sent { got += k; return answer }
        override fun close() { connected = false }
    }
    @After fun reset() { Keyboard.release(); Keyboard.sender = null }

    /** [k] 를 눌렀을 때 (키보드로 보낸 키, 터치한 자리) */
    private fun press(on: Boolean, f: Fake, k: Key, twice: Boolean = false): Pair<List<Key>, List<Int>> {
        val s = service(); Prefs(s).kbKeys = on; Keyboard.sender = f
        val w = Util.screenSize(s).x
        var c: Class<*>? = s.hunter.javaClass
        while (c != null && c.declaredFields.none { it.name == "keys" }) c = c.superclass
        c!!.getDeclaredField("keys").apply { isAccessible = true }.set(s.hunter, listOf(Key.F6, Key.ALTG, Key.ESC).associateWith { Hit(w * 0.9f, 300f, 1.0) })
        val t = taps(s) { s.hunter.pressKey(k, "시험", twice) }
        return f.got to t
    }

    @Test fun offByDefault() = check(!Prefs(org.robolectric.RuntimeEnvironment.getApplication()).kbKeys)
    @Test fun offTaps() = check(press(false, Fake(true), Key.F6) == (emptyList<Key>() to listOf(90)))
    @Test fun connectedTypes() = check(press(true, Fake(true), Key.F6) == (listOf(Key.F6) to emptyList<Int>()))
    @Test fun selfCastTypesTwice() = check(press(true, Fake(true), Key.F6, twice = true) == (listOf(Key.F6, Key.F6) to emptyList<Int>()))
    /** 못 보냈으면 퍼플 버튼으로 */
    @Test fun failedTaps() = check(press(true, Fake(true, Sent.NO), Key.F6) == (listOf(Key.F6) to listOf(90)))
    @Test fun unknownTaps() = check(press(true, Fake(true, Sent.MAYBE), Key.F6) == (listOf(Key.F6) to listOf(90)))
    /** ATS는 눌렸는지 모르면 다시 누르지 않음 (도로 꺼짐) */
    @Test fun unknownAtsIsNotRepeated() = check(press(true, Fake(true, Sent.MAYBE), Key.ALTG) == (listOf(Key.ALTG) to emptyList<Int>()))
    /** ESC·Tab·ATS 글자 버튼은 늘 퍼플 버튼 */
    @Test fun escStaysTouch() = check(press(true, Fake(true), Key.ESC) == (emptyList<Key>() to listOf(90)))
    @Test fun everySlotKeyCanBeSent() = check(Key.values().filter { it.slot != null || it == Key.ALTG }.all { Keyboard.canSend(it) })

    /** 퍼플이 앞에 없으면 다른 앱에 키가 가지 않게 보내지 않음 */
    @Test fun otherAppGetsNothing() {
        val s = service(); Prefs(s).kbKeys = true; val f = Fake(true); Keyboard.sender = f
        s.front.packages = { listOf("com.kakao.talk") }; CaptureService.active = true; tick(3000)
        kotlinx.coroutines.runBlocking { s.hunter.pressKey(Key.F6, "시험") }
        CaptureService.active = false
        check(f.got.isEmpty()) { "${f.got}" }
    }
}
