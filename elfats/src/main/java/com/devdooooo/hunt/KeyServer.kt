package com.devdooooo.hunt

import android.annotation.SuppressLint
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import java.lang.reflect.Method

/**
 * 앱이 아니라 shell 권한으로 도는 작은 프로그램 (app_process 로 실행). 키보드 입력을 시스템에 넣음.
 * `input keyevent` 는 키마다 새 프로세스를 띄워 느리므로, 한 번 띄워 두고 한 줄에 키 하나씩 받음.
 *
 * 명령은 연결한 앱의 표준 입력으로만 받음 (소켓을 열지 않아 다른 앱이 쓸 수 없음). 입력이 끊기면 끝남.
 * 받는 줄: `번호 키이름`. 답: `OK 번호 걸린ms` 또는 `ERR 번호 이유` (번호로 늦게 온 답을 가려냄)
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi")
object KeyServer {
    /** 누르고 떼는 사이. 퍼플이 게임 PC로 넘기는 동안 눌림이 사라지지 않게 */
    private const val HOLD_MS = 40L

    /** 보낼 수 있는 키 ([Key] 이름). 이 밖의 것은 받지 않음 */
    val CODES: Map<String, Int> = mapOf(
        "F1" to KeyEvent.KEYCODE_F1, "F2" to KeyEvent.KEYCODE_F2, "F3" to KeyEvent.KEYCODE_F3,
        "F5" to KeyEvent.KEYCODE_F5, "F6" to KeyEvent.KEYCODE_F6, "F7" to KeyEvent.KEYCODE_F7, "F8" to KeyEvent.KEYCODE_F8,
        "F9" to KeyEvent.KEYCODE_F9, "F10" to KeyEvent.KEYCODE_F10, "F11" to KeyEvent.KEYCODE_F11, "F12" to KeyEvent.KEYCODE_F12,
        "ALTG" to KeyEvent.KEYCODE_G)

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            val inject = injector()
            println("READY")
            while (true) {
                val line = readlnOrNull()?.trim() ?: break
                if (line.isEmpty()) continue
                val id = line.substringBefore(' '); val name = line.substringAfter(' ')
                val t = SystemClock.elapsedRealtime()
                println(try {
                    press(CODES[name] ?: error("모르는 키 $name"), alt = name == "ALTG", inject)
                    "OK $id ${SystemClock.elapsedRealtime() - t}"
                } catch (e: Throwable) { "ERR $id ${reason(e)}" })
            }
        } catch (e: Throwable) { println("FATAL ${reason(e)}") }
        System.exit(0)
    }

    private fun reason(e: Throwable): String = (e.cause ?: e).toString().replace('\n', ' ')

    /** 안드로이드 14부터 InputManagerGlobal, 그 전은 InputManager */
    private fun injector(): (InputEvent) -> Boolean {
        val cls = try { Class.forName("android.hardware.input.InputManagerGlobal") }
            catch (_: ClassNotFoundException) { Class.forName("android.hardware.input.InputManager") }
        val obj = cls.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
        val m: Method = cls.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        return { m.invoke(obj, it, 0) as Boolean }
    }

    private fun press(code: Int, alt: Boolean, inject: (InputEvent) -> Boolean) {
        val meta = if (alt) KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON else 0
        fun send(action: Int, code: Int, meta: Int, down: Long) {
            val e = KeyEvent(down, SystemClock.uptimeMillis(), action, code, 0, meta,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD)
            check(inject(e)) { "시스템이 키를 받지 않음" }
        }
        val altKey = KeyEvent.KEYCODE_ALT_LEFT
        val altDown = SystemClock.uptimeMillis()
        if (alt) { send(KeyEvent.ACTION_DOWN, altKey, meta, altDown); Thread.sleep(HOLD_MS) }
        // 중간에 실패해도 Alt 가 눌린 채로 남지 않게
        try {
            val down = SystemClock.uptimeMillis()
            send(KeyEvent.ACTION_DOWN, code, meta, down)
            Thread.sleep(HOLD_MS)
            send(KeyEvent.ACTION_UP, code, meta, down)
        } finally { if (alt) send(KeyEvent.ACTION_UP, altKey, 0, altDown) }
    }
}
