package com.devdooooo.hunt

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler

/** 실행횟수 알림: 서버에 op=run&app=elfats 로 한 번 보내고, 예전 서버의 답(check와 같음)을 받아도 인증이 그대로 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RunCountTest {
    companion object {
        val asked = mutableListOf<String>()
        init {
            URL.setURLStreamHandlerFactory { proto ->
                if (proto != "https") null else object : URLStreamHandler() {
                    override fun openConnection(u: URL): URLConnection = object : HttpURLConnection(u) {
                        override fun connect() {}
                        override fun disconnect() {}
                        override fun usingProxy() = false
                        override fun getInputStream() = run {
                            asked += u.toString()
                            """{"ok":true,"blocked":false,"expiry":"20991231","trialLeft":7,"admin":false,"now":1}""".byteInputStream()
                        }
                    }
                }
            }
        }
    }

    @Test fun runIsSentAndLicenseStays() {
        val ctx = RuntimeEnvironment.getApplication()
        val sp = ctx.getSharedPreferences("lic", 0)
        asked.clear()
        License.addRun(ctx)
        assertEquals("서버 주소가 없으면 안 보냄", 0, asked.size)
        sp.edit().putString("serverUrl", "https://server.test/exec").putLong("urlAt", System.currentTimeMillis()).commit()
        License.addRun(ctx)
        assertEquals(1, asked.size)
        check(asked[0].contains("?op=run&code=DUDU-") && asked[0].endsWith("&app=elfats")) { asked[0] }
        check(License.isLicensed(ctx) && License.canRun(ctx))
        assertEquals(7, License.trialLeft(ctx))
    }
}
