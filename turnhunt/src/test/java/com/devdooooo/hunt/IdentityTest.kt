package com.devdooooo.hunt

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 바뀌면 쓰던 사람의 인증·접근성·업데이트가 끊기는 값. 이 시험이 틀리면 시험이 아니라 코드를 되돌릴 것 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IdentityTest {
    @Test fun deviceCode() {
        val ctx = RuntimeEnvironment.getApplication()
        Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ANDROID_ID, "0123456789abcdef")
        assertEquals("DUDU-PDEV-BDC7", License.deviceCode(ctx))
    }

    @Test fun updateAddress() {
        assertEquals("https://github.com/devdooooo/test/releases/tag/turnhunt-latest", Updater.PAGE)
        assertEquals("https://api.github.com/repos/devdooooo/test/releases/tags/turnhunt-latest", Updater.API)
        assertEquals("https://github.com/devdooooo/test/releases/download/turnhunt-latest/TurnHunt.apk", Updater.APK)
    }

    @Test fun accessibilityServiceName() = assertEquals("com.devdooooo.turnhunt.TapService", App.service.name)
}
