package com.devdooooo.keytest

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
 * 받는 줄: [Keys] 이름. 답: `OK 이름 걸린ms` 또는 `ERR 이름 이유`
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi")
object KeyServer {
    /** 누르고 떼는 사이. 퍼플이 게임 PC로 넘기는 동안 눌림이 사라지지 않게 */
    private const val HOLD_MS = 40L

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            val inject = injector()
            println("READY")
            while (true) {
                val name = readlnOrNull()?.trim() ?: break
                if (name.isEmpty()) continue
                val t = SystemClock.elapsedRealtime()
                println(try {
                    press(Keys.valueOf(name), inject)
                    "OK $name ${SystemClock.elapsedRealtime() - t}"
                } catch (e: Throwable) { "ERR $name ${reason(e)}" })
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

    private fun press(k: Keys, inject: (InputEvent) -> Boolean) {
        val meta = if (k.alt) KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON else 0
        fun send(action: Int, code: Int, meta: Int, down: Long) {
            val e = KeyEvent(down, SystemClock.uptimeMillis(), action, code, 0, meta,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD)
            check(inject(e)) { "시스템이 키를 받지 않음" }
        }
        val alt = KeyEvent.KEYCODE_ALT_LEFT
        val altDown = SystemClock.uptimeMillis()
        if (k.alt) { send(KeyEvent.ACTION_DOWN, alt, meta, altDown); Thread.sleep(HOLD_MS) }
        // 중간에 실패해도 Alt 가 눌린 채로 남지 않게
        try {
            val down = SystemClock.uptimeMillis()
            send(KeyEvent.ACTION_DOWN, k.code, meta, down)
            Thread.sleep(HOLD_MS)
            send(KeyEvent.ACTION_UP, k.code, meta, down)
        } finally { if (k.alt) send(KeyEvent.ACTION_UP, alt, 0, altDown) }
    }
}
