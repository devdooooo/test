package com.devdooooo.hunt

import java.lang.reflect.InvocationTargetException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1040dp-h480dp-land-xxhdpi")
class BiusStopTest {
    private fun hunter() = Hunter(Robolectric.buildService(App.service).create().get())

    /** 실제 턴사냥 Hunter의 보호 함수와 Stop 결과 확인 */
    private fun record(hunter: Hunter, name: String, success: Boolean = false): Throwable? {
        val method = HunterBase::class.java.getDeclaredMethod(
            if (success) "recordBiusSuccess" else "recordBiusFailure",
            String::class.java
        )
        method.isAccessible = true
        return try {
            method.invoke(hunter, name)
            null
        } catch (e: InvocationTargetException) {
            e.targetException
        }
    }

    private fun assertFatal(error: Throwable?, name: String) {
        assertNotNull(error)
        val stop = requireNotNull(error)
        assertEquals("Stop", stop.javaClass.simpleName)
        val fatal = stop.javaClass.getDeclaredField("fatal")
        fatal.isAccessible = true
        assertTrue(fatal.getBoolean(stop))
        val msg = stop.javaClass.getDeclaredField("msg")
        msg.isAccessible = true
        assertEquals(
            "${name}를 3번 연속 못 샀어요. 직접 사 두고 다시 시작해 주세요",
            msg.get(stop)
        )
    }

    @Test fun thirdFailureStopsTurnHunter() {
        val h = hunter()
        val name = "순간이동 주문서"
        assertNull(record(h, name))
        assertNull(record(h, name))
        assertFatal(record(h, name), name)
    }

    @Test fun successStartsOver() {
        val h = hunter()
        val name = "순간이동 주문서"
        assertNull(record(h, name))
        assertNull(record(h, name))
        assertNull(record(h, name, success = true))
        assertNull(record(h, name))
        assertNull(record(h, name))
        assertFatal(record(h, name), name)
    }

    @Test fun anotherItemDoesNotResetOrIncreaseCount() {
        val h = hunter()
        val tp = "순간이동 주문서"
        val ret = "귀환 주문서"
        assertNull(record(h, tp))
        assertNull(record(h, ret))
        assertNull(record(h, tp))
        assertNull(record(h, ret, success = true))
        assertFatal(record(h, tp), tp)
        assertNull(record(h, ret))
        assertNull(record(h, ret))
        assertFatal(record(h, ret), ret)
    }
}
