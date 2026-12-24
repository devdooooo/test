package com.devdooooo.keytest

import android.view.KeyEvent

/** 보낼 수 있는 키 F1~F12, Alt+G. [KeyServer] 는 여기 있는 이름만 받음 */
enum class Keys(val label: String, val code: Int, val alt: Boolean = false) {
    F1("F1", KeyEvent.KEYCODE_F1), F2("F2", KeyEvent.KEYCODE_F2), F3("F3", KeyEvent.KEYCODE_F3),
    F4("F4", KeyEvent.KEYCODE_F4), F5("F5", KeyEvent.KEYCODE_F5), F6("F6", KeyEvent.KEYCODE_F6),
    F7("F7", KeyEvent.KEYCODE_F7), F8("F8", KeyEvent.KEYCODE_F8), F9("F9", KeyEvent.KEYCODE_F9),
    F10("F10", KeyEvent.KEYCODE_F10), F11("F11", KeyEvent.KEYCODE_F11), F12("F12", KeyEvent.KEYCODE_F12),
    ALTG("Alt+G", KeyEvent.KEYCODE_G, alt = true),
}
